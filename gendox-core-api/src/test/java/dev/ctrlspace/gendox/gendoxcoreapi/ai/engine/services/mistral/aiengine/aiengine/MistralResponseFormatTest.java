package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.mistral.aiengine.aiengine;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.mistral.request.MistralCompletionRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MistralResponseFormatTest {

    private final JsonMapper mapper = JsonMapper.shared();

    @Test
    void sendsTheSchemaAsJsonSchemaWithItsName() {
        ObjectNode wrapper = (ObjectNode) mapper.readTree(
                "{\"name\":\"json_response_with_actions\",\"schema\":{\"type\":\"object\",\"properties\":{\"answer\":{\"type\":\"string\"}},\"required\":[\"answer\"]}}");

        MistralCompletionRequest request = MistralCompletionRequest.builder()
                .model("mistral-small-latest")
                .response_format(MistralAiServiceAdapter.toResponseFormat(wrapper))
                .build();
        JsonNode format = mapper.valueToTree(request).get("response_format");

        assertEquals("json_schema", format.get("type").asString());
        assertEquals("json_response_with_actions", format.get("json_schema").get("name").asString());
        assertEquals(wrapper.get("schema"), format.get("json_schema").get("schema"));
    }

    @Test
    void leavesResponseFormatOutWhenNoSchemaIsGiven() {
        JsonNode json = mapper.valueToTree(MistralCompletionRequest.builder().model("mistral-small-latest").build());

        assertFalse(json.has("response_format"));
    }
}
