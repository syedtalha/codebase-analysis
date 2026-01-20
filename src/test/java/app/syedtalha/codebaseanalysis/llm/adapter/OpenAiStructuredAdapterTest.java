package app.syedtalha.codebaseanalysis.llm.adapter;

import app.syedtalha.codebaseanalysis.llm.prompt.PromptDefinition;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class OpenAiStructuredAdapterTest {

    @Mock
    private ChatModel chatModel;

    private OpenAiStructuredAdapter adapter;
    private ObjectMapper objectMapper;

    @BeforeEach
    void setUp() {
        objectMapper = new ObjectMapper();
        Resource safetyPolicy = new ByteArrayResource("Safety Policy".getBytes());
        adapter = new OpenAiStructuredAdapter(chatModel, objectMapper, safetyPolicy);
    }

    @Test
    void shouldGenerateAndParseResponse() {
        // Given
        PromptDefinition promptDef = new PromptDefinition(
                "test-prompt",
                "1.0",
                "Test Description",
                "System Prompt",
                List.of("Rule 1"),
                Map.of("type", "object"),
                new PromptDefinition.ModelParameters(0.0, 100)
        );

        String jsonResponse = "{\"result\": \"success\"}";
        ChatResponse chatResponse = new ChatResponse(List.of(new Generation(jsonResponse)));
        when(chatModel.call(any(Prompt.class))).thenReturn(chatResponse);

        // When
        TestResponse result = adapter.generate(promptDef, "User Input", TestResponse.class);

        // Then
        assertEquals("success", result.result());
    }

    record TestResponse(String result) {}
}
