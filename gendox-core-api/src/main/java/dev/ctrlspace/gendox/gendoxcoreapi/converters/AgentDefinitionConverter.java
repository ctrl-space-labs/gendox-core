package dev.ctrlspace.gendox.gendoxcoreapi.converters;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.StringNode;
import tools.jackson.dataformat.yaml.YAMLMapper;
import tools.jackson.dataformat.yaml.YAMLWriteFeature;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentSkill;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.AgentDefinitionDTO;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TypeService;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.stream.Collectors;

/**
 * An agent as its definition file (AgentDefinitionDTO), in JSON or YAML.
 */
@Component
public class AgentDefinitionConverter {

    public static final String APPLICATION_YAML = "application/yaml";

    // YAML for people to read: no "---" line, quotes only where needed, multi-line text (instructions, skills) as blocks.
    // Strings that look like numbers keep their quotes, or reading the file back would turn "123" into 123.
    private static final ObjectMapper YAML = YAMLMapper.builder()
            .disable(YAMLWriteFeature.WRITE_DOC_START_MARKER)
            .enable(YAMLWriteFeature.MINIMIZE_QUOTES)
            .enable(YAMLWriteFeature.ALWAYS_QUOTE_NUMBERS_AS_STRINGS)
            .enable(YAMLWriteFeature.LITERAL_BLOCK_STYLE)
            .changeDefaultPropertyInclusion(inclusion -> inclusion.withValueInclusion(JsonInclude.Include.NON_NULL))
            .build();

    // Unknown fields are ignored when reading
    private static final ObjectMapper YAML_READER = YAMLMapper.builder()
            .disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .build();

    private final ObjectMapper objectMapper;
    private final TypeService typeService;

    @Autowired
    public AgentDefinitionConverter(ObjectMapper objectMapper, TypeService typeService) {
        this.objectMapper = objectMapper;
        this.typeService = typeService;
    }

    public AgentDefinitionDTO toDTO(Project project) {
        ProjectAgent agent = project.getProjectAgent();

        return AgentDefinitionDTO.builder()
                .formatVersion(AgentDefinitionDTO.FORMAT_VERSION)
                .name(project.getName())
                .description(project.getDescription())
                .behavior(agent.getAgentBehavior())
                .privateAgent(agent.getPrivateAgent())
                .models(AgentDefinitionDTO.Models.builder()
                        .completion(nameOf(agent.getCompletionModel()))
                        .semanticSearch(nameOf(agent.getSemanticSearchModel()))
                        .rerank(nameOf(agent.getRerankModel()))
                        .moderation(nameOf(agent.getModerationModel()))
                        .decision(nameOf(agent.getDecisionModel()))
                        .build())
                .settings(AgentDefinitionDTO.Settings.builder()
                        .temperature(agent.getTemperature())
                        .topP(agent.getTopP())
                        .maxTokens(agent.getMaxToken())
                        .reasoningEffort(agent.getReasoningEffort())
                        .searchMode(agent.getAdvancedSearchMode())
                        .maxSearchLimit(agent.getMaxSearchLimit())
                        .maxCompletionLimit(agent.getMaxCompletionLimit())
                        .rerankEnabled(agent.getRerankEnable())
                        .moderationCheck(agent.getModerationCheck())
                        .autoTraining(project.getAutoTraining())
                        .autoDigitization(agent.getAutoDigitization())
                        .documentSplitter(agent.getDocumentSplitterType() != null ? agent.getDocumentSplitterType().getName() : null)
                        .webSearchEnabled(agent.getWebSearchEnabled())
                        .webSearchProvider(agent.getWebSearchProvider())
                        .build())
                .chatSettings(agent.getChatSettings())
                .tools(agent.getAiTools().stream()
                        .map(tool -> AgentDefinitionDTO.ToolDefinition.builder()
                                .type(tool.getType())
                                .execution(tool.getExecution())
                                .requiresApproval(tool.isRequiresApproval() ? Boolean.TRUE : null)
                                .schema(schemaOf(tool))
                                .build())
                        .toList())
                .skills(agent.getAgentSkills().stream()
                        .map(skill -> AgentDefinitionDTO.SkillDefinition.builder()
                                .name(skill.getName())
                                .description(skill.getDescription())
                                .content(skill.getContent())
                                .build())
                        .toList())
                .build();
    }

    /** Reads a definition file: YAML when the content type says so, JSON otherwise. */
    public AgentDefinitionDTO read(String body, @Nullable String contentType) throws GendoxException {
        boolean yaml = contentType != null && contentType.toLowerCase().contains("yaml");
        if (body == null || body.isBlank()) {
            throw new GendoxException("AGENT_DEFINITION_EMPTY", "The file is empty", HttpStatus.BAD_REQUEST);
        }
        try {
            AgentDefinitionDTO definition = (yaml ? YAML_READER : objectMapper).readValue(body, AgentDefinitionDTO.class);
            if (definition == null) {
                throw new GendoxException("AGENT_DEFINITION_EMPTY", "The file is empty", HttpStatus.BAD_REQUEST);
            }
            if (definition.getFormatVersion() != null && definition.getFormatVersion() != AgentDefinitionDTO.FORMAT_VERSION) {
                throw new GendoxException("AGENT_DEFINITION_VERSION", "This Gendox reads formatVersion "
                        + AgentDefinitionDTO.FORMAT_VERSION + ", not " + definition.getFormatVersion(), HttpStatus.BAD_REQUEST);
            }
            if (definition.getName() == null || definition.getName().isBlank()) {
                throw new GendoxException("AGENT_DEFINITION_NAME", "The agent needs a name", HttpStatus.BAD_REQUEST);
            }
            if (definition.getTools() != null && definition.getTools().stream()
                    .anyMatch(tool -> tool == null || tool.getSchema() == null || !tool.getSchema().isObject())) {
                throw new GendoxException("AGENT_DEFINITION_TOOL", "Each tool needs a schema object", HttpStatus.BAD_REQUEST);
            }
            if (definition.getSkills() != null && definition.getSkills().stream()
                    .anyMatch(skill -> skill == null || skill.getContent() == null || skill.getContent().isBlank())) {
                throw new GendoxException("AGENT_DEFINITION_SKILL", "Each skill needs content", HttpStatus.BAD_REQUEST);
            }
            return definition;
        } catch (JacksonException e) {
            throw new GendoxException("AGENT_DEFINITION_UNREADABLE",
                    "The file is not a valid agent definition in " + (yaml ? "YAML" : "JSON") + ": " + e.getOriginalMessage(),
                    HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * The agent with a definition's setup; fields the definition leaves out keep the agent's values.
     * Models are set by name, as the agent update expects.
     */
    public ProjectAgent toEntity(AgentDefinitionDTO definition, ProjectAgent agent) {
        AgentDefinitionDTO.Models models = definition.getModels() != null ? definition.getModels() : new AgentDefinitionDTO.Models();
        AgentDefinitionDTO.Settings settings = definition.getSettings() != null ? definition.getSettings() : new AgentDefinitionDTO.Settings();

        ProjectAgent setup = new ProjectAgent();
        setup.setId(agent.getId());
        setup.setProject(agent.getProject());
        setup.setAgentName(agent.getProject().getName());
        setup.setCreatedAt(agent.getCreatedAt());
        setup.setCreatedBy(agent.getCreatedBy());
        setup.setAgentBehavior(or(definition.getBehavior(), agent.getAgentBehavior()));
        setup.setPrivateAgent(or(definition.getPrivateAgent(), agent.getPrivateAgent()));
        setup.setCompletionModel(named(models.getCompletion(), agent.getCompletionModel()));
        setup.setSemanticSearchModel(named(models.getSemanticSearch(), agent.getSemanticSearchModel()));
        setup.setRerankModel(named(models.getRerank(), agent.getRerankModel()));
        setup.setModerationModel(named(models.getModeration(), agent.getModerationModel()));
        setup.setDecisionModel(named(models.getDecision(), agent.getDecisionModel()));
        setup.setTemperature(or(settings.getTemperature(), agent.getTemperature()));
        setup.setTopP(or(settings.getTopP(), agent.getTopP()));
        setup.setMaxToken(or(settings.getMaxTokens(), agent.getMaxToken()));
        setup.setReasoningEffort(or(settings.getReasoningEffort(), agent.getReasoningEffort()));
        setup.setAdvancedSearchMode(or(settings.getSearchMode(), agent.getAdvancedSearchMode()));
        setup.setMaxSearchLimit(or(settings.getMaxSearchLimit(), agent.getMaxSearchLimit()));
        setup.setMaxCompletionLimit(or(settings.getMaxCompletionLimit(), agent.getMaxCompletionLimit()));
        setup.setRerankEnable(or(settings.getRerankEnabled(), agent.getRerankEnable()));
        setup.setModerationCheck(or(settings.getModerationCheck(), agent.getModerationCheck()));
        setup.setAutoDigitization(or(settings.getAutoDigitization(), agent.getAutoDigitization()));
        setup.setWebSearchEnabled(or(settings.getWebSearchEnabled(), agent.getWebSearchEnabled()));
        setup.setWebSearchProvider(or(settings.getWebSearchProvider(), agent.getWebSearchProvider()));
        setup.setDocumentSplitterType(settings.getDocumentSplitter() != null
                ? typeService.getDocumentSplitterTypeByName(settings.getDocumentSplitter()) : agent.getDocumentSplitterType());
        setup.setChatSettings(or(definition.getChatSettings(), agent.getChatSettings()));
        setup.setAiTools(definition.getTools() == null ? new ArrayList<>() : definition.getTools().stream()
                .map(tool -> AiTools.builder()
                        .type("function")
                        .execution(tool.getExecution())
                        .requiresApproval(Boolean.TRUE.equals(tool.getRequiresApproval()))
                        .jsonSchema(tool.getSchema() != null ? tool.getSchema().toString() : null)
                        .build())
                .collect(Collectors.toCollection(ArrayList::new)));
        setup.setAgentSkills(definition.getSkills() == null ? new ArrayList<>() : definition.getSkills().stream()
                .map(skill -> AgentSkill.builder().content(skill.getContent()).build())
                .collect(Collectors.toCollection(ArrayList::new)));
        return setup;
    }

    private static AiModel named(String name, AiModel current) {
        if (name == null) {
            return current;
        }
        AiModel model = new AiModel();
        model.setName(name);
        return model;
    }

    private static <T> T or(T value, T current) {
        return value != null ? value : current;
    }

    public String toYaml(AgentDefinitionDTO definition) throws JacksonException {
        return YAML.writeValueAsString(definition);
    }

    private static String nameOf(AiModel model) {
        return model != null ? model.getName() : null;
    }

    // the schema as structure, so it reads as JSON or YAML rather than as one quoted string
    private JsonNode schemaOf(AiTools tool) {
        try {
            return objectMapper.readTree(tool.getJsonSchema());
        } catch (JacksonException e) {
            return StringNode.valueOf(tool.getJsonSchema());
        }
    }
}
