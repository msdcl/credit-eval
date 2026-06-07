package com.crediteval.agent.llm;

import com.crediteval.agent.TestData;
import com.crediteval.agent.model.LoanApplication;
import com.crediteval.agent.model.UnderwriteDecision;
import com.crediteval.agent.model.UnderwriteDecision.Decision;
import com.crediteval.agent.tools.CashFlowAggregator.CashFlowSummary;
import com.crediteval.agent.tools.FraudSignals.FraudReport;
import com.crediteval.agent.tools.GstConsistencyCheck.GstReport;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class OpenAiClientTest {

    private static final String URL = "https://api.openai.com/v1/chat/completions";

    private RestTemplate restTemplate;
    private MockRestServiceServer server;
    private PromptBuilder promptBuilder;
    private SchemaValidator validator;
    private OpenAiClient client;

    private final LoanApplication app = TestData.application(
            "app-1", TestData.applicant("PAN", "GSTIN", 5), List.of(), List.of());

    @BeforeEach
    void setUp() {
        restTemplate = new RestTemplate();
        server = MockRestServiceServer.createServer(restTemplate);
        promptBuilder = mock(PromptBuilder.class);
        validator = mock(SchemaValidator.class);
        when(promptBuilder.systemPrompt()).thenReturn("sys");
        when(promptBuilder.userPrompt(any(), any(), any(), any())).thenReturn("user");

        client = new OpenAiClient(promptBuilder, validator, restTemplate);
        ReflectionTestUtils.setField(client, "apiKey", "test-key");
        ReflectionTestUtils.setField(client, "model", "gpt-4o-mini");
        ReflectionTestUtils.setField(client, "maxTokens", 4096);
        ReflectionTestUtils.setField(client, "temperature", 0.0);
        ReflectionTestUtils.setField(client, "maxAttempts", 3);
        ReflectionTestUtils.setField(client, "baseUrl", "https://api.openai.com");
    }

    private static String completion(String content, int promptTokens, int completionTokens) {
        String escaped = content.replace("\\", "\\\\").replace("\"", "\\\"");
        return "{\"choices\":[{\"message\":{\"content\":\"" + escaped + "\"}}],"
                + "\"usage\":{\"prompt_tokens\":" + promptTokens
                + ",\"completion_tokens\":" + completionTokens + "}}";
    }

    private static String decisionJson(String decision) {
        return "{\"decision\":\"" + decision + "\",\"confidence\":0.9,\"reasoning\":[],\"riskFlags\":[]}";
    }

    @Test
    void retries_on_schema_failure_then_succeeds() {
        // First validation fails, second passes -> exactly two HTTP calls.
        when(validator.validate(any()))
                .thenReturn(Set.of(mock(ValidationMessage.class)))
                .thenReturn(Set.of());

        server.expect(requestTo(URL))
                .andRespond(withSuccess(completion(decisionJson("APPROVE"), 100, 50), MediaType.APPLICATION_JSON));
        server.expect(requestTo(URL))
                .andRespond(withSuccess(completion(decisionJson("APPROVE"), 120, 60), MediaType.APPLICATION_JSON));

        UnderwriteDecision d = client.decide(app, null, null, null, "d-1");

        assertThat(d.decision()).isEqualTo(Decision.APPROVE);
        // Cost reflects the *successful* (second) call's usage and the gpt-4o-mini rates.
        double expected = (120 / 1_000_000.0) * 0.15 + (60 / 1_000_000.0) * 0.60;
        assertThat(d.cost().usd()).isCloseTo(expected, within(1e-12));
        server.verify();
    }

    @Test
    void throws_after_exhausting_attempts() {
        // Validation never passes; all maxAttempts calls are made, then it gives up.
        when(validator.validate(any())).thenReturn(Set.of(mock(ValidationMessage.class)));
        for (int i = 0; i < 3; i++) {
            server.expect(requestTo(URL))
                    .andRespond(withSuccess(completion(decisionJson("APPROVE"), 10, 10), MediaType.APPLICATION_JSON));
        }

        assertThatThrownBy(() -> client.decide(app, null, null, null, "d-1"))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("Exhausted");
        server.verify();
    }

    @Test
    void parses_json_object_wrapped_in_prose() {
        when(validator.validate(any())).thenReturn(Set.of());
        String wrapped = "Sure! Here is the decision: " + decisionJson("REFER") + " — hope that helps.";
        server.expect(requestTo(URL))
                .andRespond(withSuccess(completion(wrapped, 30, 20), MediaType.APPLICATION_JSON));

        UnderwriteDecision d = client.decide(app, null, null, null, "d-2");

        assertThat(d.decision()).isEqualTo(Decision.REFER);
        server.verify();
    }

    @Test
    void fallback_rules_approve_clean_application() {
        CashFlowSummary cf = new CashFlowSummary(500_000, 300_000, 0.2, 12, Map.of(), List.of());
        GstReport gst = new GstReport(1.0, false, 0, List.of(), "clean");
        FraudReport fraud = new FraudReport(List.of(), List.of(), "none");

        assertThat(client.decideByRules(cf, gst, fraud)).isEqualTo(Decision.APPROVE);
    }

    @Test
    void fallback_rules_reject_on_fraud_or_gst_default() {
        CashFlowSummary cf = new CashFlowSummary(500_000, 300_000, 0.2, 12, Map.of(), List.of());
        GstReport cleanGst = new GstReport(1.0, false, 0, List.of(), "clean");
        FraudReport fraud = new FraudReport(List.of("repeated_round_credits"), List.of(), "flags");
        assertThat(client.decideByRules(cf, cleanGst, fraud)).isEqualTo(Decision.REJECT);

        GstReport defaulting = new GstReport(1.0, true, 1, List.of(), "defaults");
        FraudReport noFraud = new FraudReport(List.of(), List.of(), "none");
        assertThat(client.decideByRules(cf, defaulting, noFraud)).isEqualTo(Decision.REJECT);
    }

    @Test
    void fallback_rules_refer_on_volatility() {
        CashFlowSummary volatile_ = new CashFlowSummary(500_000, 300_000, 0.5, 12, Map.of(), List.of());
        GstReport gst = new GstReport(1.0, false, 0, List.of(), "clean");
        FraudReport fraud = new FraudReport(List.of(), List.of(), "none");

        assertThat(client.decideByRules(volatile_, gst, fraud)).isEqualTo(Decision.REFER);
    }
}
