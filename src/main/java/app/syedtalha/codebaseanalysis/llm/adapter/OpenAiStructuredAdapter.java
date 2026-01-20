package app.syedtalha.codebaseanalysis.llm.adapter;

import app.syedtalha.codebaseanalysis.llm.prompt.PromptDefinition;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.messages.SystemMessage;
import org.springframework.ai.chat.messages.UserMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.ai.converter.BeanOutputConverter;
import org.springframework.ai.openai.OpenAiChatOptions;
import org.springframework.ai.openai.api.ResponseFormat;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.stereotype.Component;
import org.springframework.util.StreamUtils;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Map;

@Component
public class OpenAiStructuredAdapter {

    private static final Logger logger = LoggerFactory.getLogger(OpenAiStructuredAdapter.class);

    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final String safetyPolicy;

    public OpenAiStructuredAdapter(ChatModel chatModel,
                                   ObjectMapper objectMapper,
                                   @Value("classpath:llm/policies/safety.md") Resource safetyPolicyResource) {
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        this.safetyPolicy = loadPolicy(safetyPolicyResource);
    }

    private String loadPolicy(Resource resource) {
        try {
            return StreamUtils.copyToString(resource.getInputStream(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new RuntimeException("Failed to load safety policy", e);
        }
    }

    public <T> T generate(PromptDefinition promptDef, String input, Class<T> responseType) {
        // 1. Prepare System Prompt (Policy + Definition + Rules)
        StringBuilder systemPromptBuilder = new StringBuilder();
        systemPromptBuilder.append(safetyPolicy).append("\n\n");
        systemPromptBuilder.append(promptDef.system());
        
        if (!promptDef.rules().isEmpty()) {
            systemPromptBuilder.append("\n\nRules:\n");
            for (String rule : promptDef.rules()) {
                systemPromptBuilder.append("- ").append(rule).append("\n");
            }
        }
        
        SystemMessage systemMessage = new SystemMessage(systemPromptBuilder.toString());

        // 2. Prepare User Prompt
        UserMessage userMessage = new UserMessage(input);

        // 3. Configure OpenAI Options with Structured Output
        OpenAiChatOptions options = OpenAiChatOptions.builder()
                .temperature(promptDef.parameters().temperature())
                .maxTokens(promptDef.parameters().maxTokens())
                .responseFormat(ResponseFormat.builder()
                        .type(ResponseFormat.Type.JSON_SCHEMA)
                        .jsonSchema(ResponseFormat.JsonSchema.builder()
                                .name(promptDef.name())
                                .strict(true)
                                .schema(promptDef.schema())
                                .build())
                        .build())
                .build();

        // 4. Execute Call
        Prompt prompt = new Prompt(java.util.List.of(systemMessage, userMessage), options);
        ChatResponse response = chatModel.call(prompt);

        // 5. Parse Response using BeanOutputConverter
        String content = response.getResult().getOutput().getText();
        try {
            BeanOutputConverter<T> converter = new BeanOutputConverter<>(responseType, objectMapper);
            return converter.convert(content);
        } catch (Exception e) {
            logger.error("Failed to parse LLM output using BeanOutputConverter. Falling back to manual ObjectMapper.", e);
            try {
                return objectMapper.readValue(content, responseType);
            } catch (JsonProcessingException ex) {
                throw new RuntimeException("Failed to parse LLM output to " + responseType.getSimpleName(), ex);
            }
        }
    }
}
