package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.openai.aiengine.aiengine;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import static org.junit.jupiter.api.Assertions.assertEquals;

class GoogleThinkingConfigTest {

    private final JsonMapper mapper = JsonMapper.builder().build();

    private String body(String modelId, String effort) {
        return mapper.writeValueAsString(OpenAiServiceAdapter.googleThinking(modelId, effort));
    }

    @Test
    @DisplayName("Gemini 2.x is told not to think with a zero budget")
    void gemini2UsesBudget() {
        assertEquals("{\"google\":{\"thinking_config\":{\"thinking_budget\":0}}}",
                body("gemini-2.5-flash", "none"));
    }

    @Test
    @DisplayName("Gemini 3 and later get the lowest level, never a budget")
    void gemini3UsesLowLevel() {
        assertEquals("{\"google\":{\"thinking_config\":{\"thinking_level\":\"low\"}}}",
                body("gemini-3.8-flash", "none"));
        assertEquals("{\"google\":{\"thinking_config\":{\"thinking_level\":\"low\"}}}",
                body("gemini-4-neon", "minimal"));
    }

    @Test
    @DisplayName("a tuned Vertex endpoint, whose id names no model, gets the level")
    void tunedEndpointUsesLevel() {
        assertEquals("{\"google\":{\"thinking_config\":{\"thinking_level\":\"low\"}}}",
                body("4733705420831457280", "none"));
        assertEquals("{\"google\":{\"thinking_config\":{\"thinking_level\":\"low\"}}}",
                body("4733705420831457280", null));
    }

    @Test
    @DisplayName("a chosen effort is sent as the level, with thoughts returned")
    void chosenEffort() {
        assertEquals("{\"google\":{\"thinking_config\":{\"thinking_level\":\"high\",\"include_thoughts\":true}}}",
                body("4733705420831457280", "high"));
        assertEquals("{\"google\":{\"thinking_config\":{\"thinking_level\":\"medium\",\"include_thoughts\":true}}}",
                body("gemini-2.5-pro", "medium"));
    }
}
