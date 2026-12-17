package dev.ctrlspace.gendox.gendoxcoreapi.converters;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.dataformat.yaml.YAMLMapper;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.AgentDefinitionDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import org.springframework.http.HttpStatus;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class AgentDefinitionConverterTest {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final AgentDefinitionConverter converter = new AgentDefinitionConverter(json, null);

    @Test
    void jsonAndYamlPreserveApprovalOnImport() throws Exception {
        String file = """
                {"formatVersion":1,"name":"Briefing","tools":[{"execution":"CLIENT",
                 "requiresApproval":true,"schema":{"name":"send_briefing"}}]}
                """;
        AgentDefinitionDTO definition = converter.read(file, "application/json");
        assertEquals(Boolean.TRUE, definition.getTools().getFirst().getRequiresApproval());
        assertEquals(definition, converter.read(converter.toYaml(definition), "application/yaml; charset=UTF-8"));
    }

    @Test
    void rejectsIncompleteFilesBeforeCreatingTheProject() {
        for (String file : List.of("{}", "{\"name\":\"  \"}", "{\"name\":\"A\",\"tools\":[null]}",
                "{\"name\":\"A\",\"tools\":[{}]}", "{\"name\":\"A\",\"skills\":[null]}",
                "{\"name\":\"A\",\"skills\":[{}]}")) {
            for (String type : List.of("application/json", "application/yaml")) {
                GendoxException error = assertThrows(GendoxException.class, () -> converter.read(file, type));
                assertEquals(HttpStatus.BAD_REQUEST, error.getHttpStatus());
            }
        }
    }

    @Test
    void yamlReadsBackWithTheSameTypesAsJson() throws Exception {
        JsonNode schema = json.readTree("""
                {"name": "pick", "parameters": {"type": "object", "properties": {
                  "code": {"type": "string", "enum": ["123", "1.5", "true", "null", "007"]},
                  "count": {"type": "integer", "minimum": 1}
                }}}
                """);
        AgentDefinitionDTO definition = AgentDefinitionDTO.builder()
                .formatVersion(AgentDefinitionDTO.FORMAT_VERSION)
                .name("123")
                .behavior("Line one\nLine two")
                .tools(List.of(AgentDefinitionDTO.ToolDefinition.builder().type("function").execution("ACTION").schema(schema).build()))
                .build();

        JsonNode fromYaml = YAMLMapper.builder().build().readTree(converter.toYaml(definition));

        assertEquals(json.valueToTree(definition), fromYaml);
    }
}
