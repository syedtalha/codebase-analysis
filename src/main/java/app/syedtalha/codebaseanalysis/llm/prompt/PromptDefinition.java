package app.syedtalha.codebaseanalysis.llm.prompt;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.annotation.JsonDeserialize;

import java.io.IOException;
import java.util.List;

public record PromptDefinition(
    String name,
    String version,
    String description,
    String system,
    List<String> rules,
    @JsonDeserialize(using = SchemaDeserializer.class)
    String schema,
    ModelParameters parameters
) {

    public PromptDefinition {
        rules = rules != null ? List.copyOf(rules) : List.of();
    }

    public record ModelParameters(
        Double temperature,
        Integer maxTokens
    ) {}

    public static class SchemaDeserializer extends JsonDeserializer<String> {
        @Override
        public String deserialize(JsonParser p, DeserializationContext ctxt) throws IOException {
            JsonNode node = p.getCodec().readTree(p);
            return node.toString();
        }
    }
}
