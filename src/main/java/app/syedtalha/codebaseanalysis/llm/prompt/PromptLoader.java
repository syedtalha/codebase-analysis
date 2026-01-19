package app.syedtalha.codebaseanalysis.llm.prompt;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import jakarta.annotation.PostConstruct;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

@Component
public class PromptLoader {

    private final Map<String, PromptDefinition> promptCache = new HashMap<>();
    private final ObjectMapper yamlMapper;

    public PromptLoader() {
        this.yamlMapper = new ObjectMapper(new YAMLFactory());
    }

    @PostConstruct
    public void loadPrompts() throws IOException {
        PathMatchingResourcePatternResolver resolver = new PathMatchingResourcePatternResolver();
        Resource[] resources = resolver.getResources("classpath:llm/prompts/*.yaml");

        for (Resource resource : resources) {
            try {
                if (resource.contentLength() == 0) {
                    continue; // Skip empty files
                }
                PromptDefinition prompt = yamlMapper.readValue(resource.getInputStream(), PromptDefinition.class);
                if (prompt.name() == null) {
                    throw new IllegalStateException("Prompt name is missing in " + resource.getFilename());
                }
                promptCache.put(prompt.name(), prompt);
            } catch (Exception e) {
                throw new IOException("Failed to parse prompt file: " + resource.getFilename(), e);
            }
        }
    }

    public Optional<PromptDefinition> getPrompt(String name) {
        return Optional.ofNullable(promptCache.get(name));
    }
    
    public Map<String, PromptDefinition> getAllPrompts() {
        return Collections.unmodifiableMap(promptCache);
    }
}
