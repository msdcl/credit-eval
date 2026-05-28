package com.crediteval.agent.llm;

import com.crediteval.agent.model.LoanApplication;
import com.crediteval.agent.tools.CashFlowAggregator.CashFlowSummary;
import com.crediteval.agent.tools.FraudSignals.FraudReport;
import com.crediteval.agent.tools.GstConsistencyCheck.GstReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.annotation.PostConstruct;
import java.io.IOException;
import java.nio.charset.StandardCharsets;

@Component
public class PromptBuilder {

    private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

    @Value("${underwrite.prompt-version:v5}")
    private String promptVersion;

    private String systemTemplate;

    @PostConstruct
    public void load() throws IOException {
        var resource = getClass().getResourceAsStream("/prompts/" + promptVersion + ".md");
        if (resource == null) {
            throw new IllegalStateException("Prompt version not found on classpath: " + promptVersion);
        }
        systemTemplate = new String(resource.readAllBytes(), StandardCharsets.UTF_8);
    }

    public String getPromptVersion() {
        return promptVersion;
    }

    public String systemPrompt() {
        return systemTemplate;
    }

    public String userPrompt(LoanApplication app, CashFlowSummary cashFlow, GstReport gst, FraudReport fraud) {
        try {
            return """
                    ## Loan Application
                    %s

                    ## Tool Output: Cash Flow Aggregator
                    %s

                    ## Tool Output: GST Consistency Check
                    %s

                    ## Tool Output: Fraud Signals
                    %s

                    Produce the final underwriting decision as a single JSON object matching the schema. No prose, no markdown fences, no commentary.
                    """.formatted(
                    MAPPER.writeValueAsString(app),
                    MAPPER.writeValueAsString(cashFlow),
                    MAPPER.writeValueAsString(gst),
                    MAPPER.writeValueAsString(fraud)
            );
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize prompt", e);
        }
    }
}
