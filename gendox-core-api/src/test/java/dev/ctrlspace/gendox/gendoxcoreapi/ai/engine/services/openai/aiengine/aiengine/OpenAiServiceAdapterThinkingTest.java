package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.openai.aiengine.aiengine;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.converters.OpenAiCompletionResponseConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.AiModelMessage;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.AiModelRequestParams;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.CompletionResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.openai.response.OpenAiCompletionResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.openai.response.Usage;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModelProvider;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.http.HttpEntity;
import org.springframework.http.ResponseEntity;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** The thinking settings sent to Google's models. */
class OpenAiServiceAdapterThinkingTest {

    final ObjectMapper json = JsonMapper.builder().build();
    final RestTemplate http = mock(RestTemplate.class);
    final OpenAiCompletionResponseConverter converter = mock(OpenAiCompletionResponseConverter.class);
    final OpenAiServiceAdapter adapter = new OpenAiServiceAdapter(null, null, converter, null, null, null, null, json, http);

    @Test
    void gemmaIsToldNotToThinkWithTheMinimalLevelAndNoBudget() {
        assertEquals(json.readTree("{\"thinking_level\":\"minimal\"}"), thinkingSentTo("gemma-4-31b-it", false, null));
    }

    @Test
    void aReasoningModelGetsItsLevelAndReturnsItsThoughts() {
        assertEquals(json.readTree("{\"thinking_level\":\"medium\",\"include_thoughts\":true}"),
                thinkingSentTo("gemini-4-neon", true, "medium"));
    }

    @Test
    void aReasoningModelWithoutEffortGetsNoBudget() {
        assertEquals(json.readTree("{\"thinking_budget\":0}"), thinkingSentTo("gemini-2.5-flash", true, "none"));
    }

    private JsonNode thinkingSentTo(String modelName, boolean supportsReasoning, String effort) {
        AiModelProvider gemini = new AiModelProvider();
        gemini.setName("GEMINI");
        AiModel model = new AiModel();
        model.setId(UUID.randomUUID());
        model.setModel(modelName);
        model.setUrl("http://google.test/completions");
        model.setAiModelProvider(gemini);
        model.setSupportsReasoning(supportsReasoning);
        model.setDefaultReasoningEffort(effort);

        CompletionResponse response = new CompletionResponse();
        response.setUsage(Usage.builder().promptTokens(1).completionTokens(1).totalTokens(2).build());
        when(converter.toCompletionResponse(any())).thenReturn(response);
        when(http.postForEntity(anyString(), any(), eq(OpenAiCompletionResponse.class)))
                .thenReturn(ResponseEntity.ok(new OpenAiCompletionResponse()));

        adapter.askCompletion(new ArrayList<>(List.of(AiModelMessage.builder().role("user").content("Hi").build())),
                "Write a title", model, AiModelRequestParams.builder().maxTokens(1000L).build(), "key", List.of(), null, null, null);

        ArgumentCaptor<HttpEntity<?>> sent = ArgumentCaptor.captor();
        verify(http).postForEntity(anyString(), sent.capture(), eq(OpenAiCompletionResponse.class));
        return json.readTree(json.writeValueAsString(sent.getValue().getBody()))
                .path("extra_body").path("google").path("thinking_config");
    }
}
