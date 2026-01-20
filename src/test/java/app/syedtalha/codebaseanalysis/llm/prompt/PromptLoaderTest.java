package app.syedtalha.codebaseanalysis.llm.prompt;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

class PromptLoaderTest {

    private PromptLoader promptLoader;

    @BeforeEach
    void setUp() {
        promptLoader = new PromptLoader();
    }

    @Test
    void shouldLoadPromptsFromClasspath() throws IOException {
        promptLoader.loadPrompts();
        
        Optional<PromptDefinition> overviewPrompt = promptLoader.getPrompt("overview");
        assertTrue(overviewPrompt.isPresent());
        assertEquals("overview", overviewPrompt.get().name());
        assertEquals("1.0.0", overviewPrompt.get().version());
        assertNotNull(overviewPrompt.get().schema());
        assertFalse(overviewPrompt.get().schema().isEmpty());
        assertEquals(0.0, overviewPrompt.get().parameters().temperature());
    }
}
