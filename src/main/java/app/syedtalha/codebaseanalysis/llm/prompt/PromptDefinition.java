package app.syedtalha.codebaseanalysis.llm.prompt;

import java.util.List;
import java.util.Map;

public record PromptDefinition(
    String name,
    String version,
    String description,
    String system,
    List<String> rules,
    Map<String, Object> schema,
    ModelParameters parameters
) {

    public PromptDefinition {
        rules = rules != null ? List.copyOf(rules) : List.of();
        schema = schema != null ? Map.copyOf(schema) : Map.of();
    }

    public record ModelParameters(
        Double temperature,
        Integer maxTokens
    ) {}
}
