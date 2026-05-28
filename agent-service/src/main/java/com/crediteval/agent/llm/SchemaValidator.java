package com.crediteval.agent.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import jakarta.annotation.PostConstruct;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Set;

@Component
public class SchemaValidator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonSchema schema;

    @PostConstruct
    public void load() throws IOException {
        var stream = getClass().getResourceAsStream("/schemas/decision.schema.json");
        if (stream == null) {
            throw new IllegalStateException("decision.schema.json not on classpath");
        }
        JsonNode schemaNode = MAPPER.readTree(stream);
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
        this.schema = factory.getSchema(schemaNode);
    }

    public Set<ValidationMessage> validate(JsonNode node) {
        return schema.validate(node);
    }
}
