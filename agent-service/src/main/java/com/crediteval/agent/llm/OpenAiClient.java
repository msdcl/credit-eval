package com.crediteval.agent.llm;

import com.crediteval.agent.model.LoanApplication;
import com.crediteval.agent.model.UnderwriteDecision;
import com.crediteval.agent.model.UnderwriteDecision.Cost;
import com.crediteval.agent.model.UnderwriteDecision.Decision;
import com.crediteval.agent.tools.CashFlowAggregator.CashFlowSummary;
import com.crediteval.agent.tools.FraudSignals.FraudReport;
import com.crediteval.agent.tools.GstConsistencyCheck.GstReport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.ValidationMessage;
import io.github.resilience4j.circuitbreaker.annotation.CircuitBreaker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Calls the OpenAI Chat Completions API directly via HTTP (no external SDK,
 * keeps the dependency surface small). Builds the prompt, requests strict JSON
 * output via response_format, validates the response against
 * decision.schema.json, and retries on schema failure.
 *
 * Pricing constants below are for gpt-4o-mini; update them if you change the
 * model before quoting cost numbers.
 */
@Component
public class OpenAiClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiClient.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    // gpt-4o-mini pricing (USD per 1M tokens). Update if you switch models.
    private static final double USD_PER_INPUT_MTOK = 0.15;
    private static final double USD_PER_OUTPUT_MTOK = 0.60;

    private final PromptBuilder promptBuilder;
    private final SchemaValidator validator;
    private final RestTemplate http = buildRestTemplate();

    /**
     * Bounded connect/read timeouts so a stalled OpenAI socket fails fast into the
     * schema-retry loop and, if it persists, the Resilience4j circuit breaker —
     * rather than blocking the request thread indefinitely (a no-timeout client can
     * hang a worker for hours on a single dropped connection).
     */
    private static RestTemplate buildRestTemplate() {
        var factory = new org.springframework.http.client.SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(10_000);
        factory.setReadTimeout(45_000);
        return new RestTemplate(factory);
    }

    @Value("${openai.api-key:}")
    private String apiKey;

    @Value("${openai.model:gpt-4o-mini}")
    private String model;

    @Value("${openai.max-tokens:4096}")
    private int maxTokens;

    @Value("${openai.temperature:0}")
    private double temperature;

    @Value("${underwrite.schema-retry-max-attempts:3}")
    private int maxAttempts;

    @Value("${openai.base-url:https://api.openai.com}")
    private String baseUrl;

    public OpenAiClient(PromptBuilder promptBuilder, SchemaValidator validator) {
        this.promptBuilder = promptBuilder;
        this.validator = validator;
    }

    @CircuitBreaker(name = "openai", fallbackMethod = "fallbackDecide")
    public UnderwriteDecision decide(LoanApplication app,
                                     CashFlowSummary cashFlow,
                                     GstReport gst,
                                     FraudReport fraud,
                                     String decisionId) {

        String system = promptBuilder.systemPrompt();
        String user = promptBuilder.userPrompt(app, cashFlow, gst, fraud);

        Throwable lastError = null;
        for (int attempt = 1; attempt <= maxAttempts; attempt++) {
            try {
                OpenAiResponse resp = callApi(system, user);
                JsonNode parsed = parseJson(resp.text);
                Set<ValidationMessage> errors = validator.validate(parsed);
                if (errors.isEmpty()) {
                    return toDecision(parsed, decisionId, app.applicationId(), resp);
                }
                log.warn("schema validation failed on attempt {} : {}", attempt, errors);
                user = user + "\n\nYour previous response failed schema validation: "
                        + errors + ". Return ONLY a JSON object matching the schema.";
            } catch (Exception e) {
                lastError = e;
                log.warn("LLM call failed on attempt {} : {}", attempt, e.getMessage());
            }
        }
        throw new RuntimeException("Exhausted " + maxAttempts + " attempts", lastError);
    }

    private OpenAiResponse callApi(String system, String user) {
        if (apiKey == null || apiKey.isBlank()) {
            throw new IllegalStateException("OPENAI_API_KEY is not set");
        }
        Map<String, Object> body = new HashMap<>();
        body.put("model", model);
        body.put("max_tokens", maxTokens);
        body.put("temperature", temperature);
        // Force valid JSON output. Safe because the prompt explicitly asks for JSON.
        body.put("response_format", Map.of("type", "json_object"));
        body.put("messages", List.of(
                Map.of("role", "system", "content", system),
                Map.of("role", "user", "content", user)));

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(apiKey);
        headers.setContentType(MediaType.APPLICATION_JSON);

        @SuppressWarnings("unchecked")
        Map<String, Object> resp = http.postForObject(
                baseUrl + "/v1/chat/completions",
                new HttpEntity<>(body, headers),
                Map.class);

        if (resp == null) throw new RuntimeException("null response");

        @SuppressWarnings("unchecked")
        List<Map<String, Object>> choices = (List<Map<String, Object>>) resp.get("choices");
        if (choices == null || choices.isEmpty()) throw new RuntimeException("no choices in response");

        @SuppressWarnings("unchecked")
        Map<String, Object> message = (Map<String, Object>) choices.get(0).get("message");
        String text = message == null ? null : (String) message.get("content");
        if (text == null || text.isBlank()) throw new RuntimeException("no message content");

        @SuppressWarnings("unchecked")
        Map<String, Object> usage = (Map<String, Object>) resp.get("usage");
        int promptTokens = usage == null ? 0 : ((Number) usage.getOrDefault("prompt_tokens", 0)).intValue();
        int completionTokens = usage == null ? 0 : ((Number) usage.getOrDefault("completion_tokens", 0)).intValue();

        double usd = (promptTokens / 1_000_000.0) * USD_PER_INPUT_MTOK
                + (completionTokens / 1_000_000.0) * USD_PER_OUTPUT_MTOK;

        return new OpenAiResponse(text, promptTokens, completionTokens, usd);
    }

    private JsonNode parseJson(String text) throws Exception {
        String trimmed = text.trim();
        int start = trimmed.indexOf('{');
        int end = trimmed.lastIndexOf('}');
        if (start < 0 || end < 0 || end <= start) {
            throw new RuntimeException("no JSON object found in response");
        }
        return MAPPER.readTree(trimmed.substring(start, end + 1));
    }

    private UnderwriteDecision toDecision(JsonNode node, String decisionId, String applicationId, OpenAiResponse resp) {
        String decisionStr = node.path("decision").asText("REFER").toUpperCase();
        Decision decision = Decision.valueOf(decisionStr);
        double confidence = node.path("confidence").asDouble(0.0);

        List<UnderwriteDecision.CitedClaim> reasoning = new java.util.ArrayList<>();
        node.path("reasoning").forEach(c -> reasoning.add(new UnderwriteDecision.CitedClaim(
                c.path("claim").asText(),
                c.path("evidenceRef").asText(),
                c.path("value").asDouble(0.0))));

        List<String> riskFlags = new java.util.ArrayList<>();
        node.path("riskFlags").forEach(f -> riskFlags.add(f.asText()));

        return new UnderwriteDecision(
                decisionId,
                applicationId,
                decision,
                confidence,
                reasoning,
                riskFlags,
                new Cost(resp.promptTokens, resp.completionTokens, resp.usd),
                0L);
    }

    @SuppressWarnings("unused")
    private UnderwriteDecision fallbackDecide(LoanApplication app,
                                              CashFlowSummary cashFlow,
                                              GstReport gst,
                                              FraudReport fraud,
                                              String decisionId,
                                              Throwable t) {
        log.warn("LLM circuit-broken, falling back to deterministic rule scorer: {}", t.getMessage());
        Decision d = decideByRules(cashFlow, gst, fraud);
        return new UnderwriteDecision(
                decisionId,
                app.applicationId(),
                d,
                0.5,
                List.of(new UnderwriteDecision.CitedClaim("fallback rule-based decision", "fraud_signal_fallback", 0.0)),
                List.of("llm_unavailable_fallback"),
                new Cost(0, 0, 0.0),
                0L);
    }

    private Decision decideByRules(CashFlowSummary cashFlow, GstReport gst, FraudReport fraud) {
        if (!fraud.flags().isEmpty() || gst.hasFilingDefaults()) return Decision.REJECT;
        if (cashFlow.volatility() > 0.4 || gst.bankToGstRatio() > 1.5 || gst.bankToGstRatio() < 0.5) return Decision.REFER;
        return Decision.APPROVE;
    }

    private record OpenAiResponse(String text, int promptTokens, int completionTokens, double usd) {}
}
