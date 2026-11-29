package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.cohere.aiengine.aiengine;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.cohere.request.CohereCompletionRequest;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class CohereResponseFormatTest {

    private final JsonMapper mapper = JsonMapper.shared();

    @Test
    void sendsTheSchemaWithoutItsWrapperAsJsonObject() {
        ObjectNode wrapper = (ObjectNode) mapper.readTree(
                "{\"name\":\"json_response_with_actions\",\"schema\":{\"type\":\"object\",\"properties\":{\"answer\":{\"type\":\"string\"}},\"required\":[\"answer\"]}}");

        CohereCompletionRequest request = CohereCompletionRequest.builder()
                .model("command-r7b-12-2024")
                .response_format(CohereAiServiceAdapter.toResponseFormat(wrapper))
                .build();
        JsonNode format = mapper.valueToTree(request).get("response_format");

        assertEquals("json_object", format.get("type").asString());
        assertEquals(wrapper.get("schema"), format.get("json_schema"));
        assertFalse(format.get("json_schema").has("name"));
    }

    @Test
    void leavesResponseFormatOutWhenNoSchemaIsGiven() {
        JsonNode json = mapper.valueToTree(CohereCompletionRequest.builder().model("command-r7b-12-2024").build());

        assertFalse(json.has("response_format"));
    }
}
