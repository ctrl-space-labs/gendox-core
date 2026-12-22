package dev.ctrlspace.gendox.gendoxcoreapi.services;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.AiModelRequestParams;
import dev.ctrlspace.gendox.authentication.ApiKeyAuthenticationToken;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.ClientTools;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.WebPageReadTool;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.WebSearchTool;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolRegistry;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolSource;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.*;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.ChatThreadRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TemplateRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch.WebSearchService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.skills.SkillService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CancellationToken;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.DocumentUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.templates.agents.ChatTemplateAuthor;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.templates.agents.SectionTemplateAuthor;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.artifacts.CreateArtifactTool;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.artifacts.ReadArtifactDataTool;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.artifacts.ReadArtifactTool;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.artifacts.ShowWidgetTool;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.artifacts.UpdateArtifactTool;
import org.springframework.beans.factory.annotation.Value;
import org.apache.logging.log4j.util.Strings;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.stream.Collectors;

/**
 * Works out what one completion runs with: the agent's settings, replaced by whatever the caller
 * overrides, plus the skills and their tools. A caller without a project has to give every value.
 */
@Service
public class CompletionRuntimeContextResolver {

    private final Logger logger = LoggerFactory.getLogger(CompletionRuntimeContextResolver.class);

    private final TemplateRepository templateRepository;
    private final TypeService typeService;
    private final EmbeddingService embeddingService;
    private final DocumentUtils documentUtils;
    private final ObjectMapper objectMapper;
    private final AiModelService aiModelService;
    private final AiToolRegistry aiToolRegistry;
    private final List<AiToolSource> toolSources;
    private final SkillService skillService;
    private final MessageLocalContextService messageLocalContextService;
    private final SubscriptionValidationService subscriptionValidationService;
    private final ArtifactService artifactService;
    private final WebSearchService webSearchService;
    private final ChatThreadRepository chatThreadRepository;

    /** Where a prompt comes from, for the tools offered only in some places. */
    enum Channel {
        /** the Gendox app, and what Gendox runs itself: task runs, sub-agents */
        APP,
        /** the chat widget on a website */
        WIDGET,
        /** the desktop app */
        DESKTOP,
        /** the Gendox CLI in a terminal: no page to show a widget in */
        CLI,
        /** the REST API, with an API key */
        API,
        /** A turn without an attached client. Approval may still come from any signed-in device. */
        UNATTENDED
    }

    /** The channels where an agent with web search on gets web_search and web_page_read. A channel is added or removed here. */
    static final Set<Channel> WEB_SEARCH_CHANNELS = EnumSet.of(Channel.APP, Channel.DESKTOP, Channel.CLI, Channel.API, Channel.UNATTENDED);

    /** The channels that can show a widget; elsewhere show_widget is not offered. A channel is added or removed here. */
    static final Set<Channel> WIDGET_CHANNELS = EnumSet.of(Channel.APP, Channel.WIDGET, Channel.DESKTOP, Channel.API);

    /** The local context the widget sends with every prompt. */
    public static final String GENDOX_WIDGET_CONTEXT = "GENDOX_WIDGET";

    static final Set<String> ARTIFACT_WRITING_TOOLS = Set.of(CreateArtifactTool.NAME, UpdateArtifactTool.NAME);
    // widgets go with artifacts: the same skill brings them and the same plan allows them
    static final Set<String> ARTIFACT_TOOLS = Set.of(CreateArtifactTool.NAME, UpdateArtifactTool.NAME, ReadArtifactTool.NAME,
            ReadArtifactDataTool.NAME, ShowWidgetTool.NAME);
    // what a public thread must not get: tools that store artifacts or read them back. A widget stores nothing
    static final Set<String> STORED_ARTIFACT_TOOLS = Set.of(CreateArtifactTool.NAME, UpdateArtifactTool.NAME,
            ReadArtifactTool.NAME, ReadArtifactDataTool.NAME);

    /**
     * Output tokens a completion gets at least when it may write an artifact.
     */
    @Value("${gendox.artifacts.min-output-tokens:16000}")
    private long minArtifactOutputTokens = 16_000;

    public CompletionRuntimeContextResolver(TemplateRepository templateRepository,
                                            TypeService typeService,
                                            EmbeddingService embeddingService,
                                            DocumentUtils documentUtils,
                                            ObjectMapper objectMapper,
                                            AiModelService aiModelService,
                                            AiToolRegistry aiToolRegistry,
                                            SkillService skillService,
                                            MessageLocalContextService messageLocalContextService,
                                            SubscriptionValidationService subscriptionValidationService,
                                            ArtifactService artifactService,
                                            WebSearchService webSearchService,
                                            ChatThreadRepository chatThreadRepository,
                                            List<AiToolSource> toolSources) {
        this.toolSources = toolSources;
        this.templateRepository = templateRepository;
        this.typeService = typeService;
        this.embeddingService = embeddingService;
        this.documentUtils = documentUtils;
        this.objectMapper = objectMapper;
        this.artifactService = artifactService;
        this.webSearchService = webSearchService;
        this.chatThreadRepository = chatThreadRepository;
        this.subscriptionValidationService = subscriptionValidationService;
        this.aiModelService = aiModelService;
        this.aiToolRegistry = aiToolRegistry;
        this.skillService = skillService;
        this.messageLocalContextService = messageLocalContextService;
    }

    void addConnectedTools(Map<String, AiTools> tools, Project project, Message prompt) {
        if (toolSources.isEmpty() || !Boolean.TRUE.equals(project.getProjectAgent().getPrivateAgent())) return;
        Channel channel = channelOf(prompt);
        if (channel == Channel.WIDGET || channel == Channel.API) return;
        for (var source : toolSources) {
            for (var tool : source.tools(project, prompt)) {
                tools.put(toolName(tool), tool);
            }
        }
    }

    public CompletionRuntimeContext resolve(Message message,
                                            List<DocumentInstanceSectionDTO> nearestSections,
                                            @Nullable Project project,
                                            @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        ProjectAgent agent = Optional.ofNullable(project)
                .map(Project::getProjectAgent)
                .orElse(null);

        List<AgentSkill> agentSkills = skillsFor(agent, message, overrides);

        boolean compact = overrides != null && overrides.isContextSummary();
        String question = compact ? "Summarize the conversation so far." : resolveQuestion(message, nearestSections, agent);
        String agentRole = appendInstructions(appendSkillsHeader(resolveSystemPrompt(agent, overrides), agentSkills), overrides);
        UUID organizationId = resolveOrganizationId(project, overrides);
        AiModel completionModel = resolveCompletionModel(agent, overrides, organizationId);
        String completionApiKey = resolveCompletionApiKey(agent, overrides, completionModel, organizationId);
        Double temperature = resolveTemperature(agent, overrides);
        Double topP = resolveTopP(agent, overrides);
        UUID projectId = resolveProjectId(project, overrides);
        UUID createdByAgentUserId = resolveCreatedByAgentUserId(agent, overrides);
        // the tools before the output limit: the floor depends on which tools remain
        List<AiTools> availableTools = List.of();
        if (!compact) {
            Channel channel = channelOf(message);
            if ((channel == Channel.APP || channel == Channel.DESKTOP) && !hasSystemPromptOverride(overrides)) {
                agentRole += "\n\nWhen asking the user to choose, you may end with a question ending in ? "
                        + "followed by 2 to 5 short numbered options, one per line (80 characters each at most). "
                        + "The chat can offer these as editable replies. Never use them for tool approvals.";
            }
            availableTools = resolveAvailableTools(agent, overrides, agentSkills, clientToolNames(message, overrides));
            availableTools = withWebTools(availableTools, agent, channel, organizationId);
            availableTools = withArtifactToolsIfPlanAllows(availableTools, organizationId);
            availableTools = withoutArtifactToolsInPublicThreads(availableTools, message.getThreadId());
            availableTools = toolsForChannel(availableTools, channel);
        }
        Long maxTokens = withArtifactOutputFloor(resolveMaxTokens(agent, overrides), availableTools);

        AiModelRequestParams aiModelRequestParams = AiModelRequestParams.builder()
                .maxTokens(maxTokens)
                .temperature(temperature)
                .topP(topP)
                .reasoningEffort(resolveReasoningEffort(agent, overrides))
                .build();

        CancellationToken cancellationToken = Optional.ofNullable(overrides)
                .map(CompletionRuntimeOverridesDTO::getCancellationToken)
                .orElse(null);

        return new CompletionRuntimeContext(
                project,
                agent,
                question,
                agentRole,
                completionModel,
                completionApiKey,
                aiModelRequestParams,
                availableTools,
                projectId,
                organizationId,
                createdByAgentUserId,
                cancellationToken
        );
    }

    private String resolveQuestion(Message message,
                                   List<DocumentInstanceSectionDTO> nearestSections,
                                   @Nullable ProjectAgent agent) throws GendoxException {
        if (agent == null) {
            return message.getValue();
        }
        return convertToAiModelTextQuestion(message, nearestSections, agent);
    }

    private UUID resolveProjectId(@Nullable Project project,
                                  @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        if (project != null) return project.getId();
        if (overrides != null && overrides.getProjectId() != null) return overrides.getProjectId();
        throw missingOverrideException("projectId");
    }

    private UUID resolveOrganizationId(@Nullable Project project,
                                       @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        if (project != null) return project.getOrganizationId();
        if (overrides != null && overrides.getOrganizationId() != null) return overrides.getOrganizationId();
        throw missingOverrideException("organizationId");
    }

    private UUID resolveCreatedByAgentUserId(@Nullable ProjectAgent agent,
                                             @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        if (agent != null && agent.getUserId() != null) return agent.getUserId();
        if (overrides != null && overrides.getCreatedByAgentUserId() != null)
            return overrides.getCreatedByAgentUserId();
        throw missingOverrideException("createdByAgentUserId");
    }

    // package-private for tests
    List<AiTools> resolveAvailableTools(@Nullable ProjectAgent agent,
                                                 @Nullable CompletionRuntimeOverridesDTO overrides,
                                                 List<AgentSkill> agentSkills) {
        return resolveAvailableTools(agent, overrides, agentSkills, List.of());
    }

    // package-private for tests
    List<AiTools> resolveAvailableTools(@Nullable ProjectAgent agent,
                                                 @Nullable CompletionRuntimeOverridesDTO overrides,
                                                 List<AgentSkill> agentSkills,
                                                 List<String> clientToolNames) {
        List<AiTools> tools;
        if (overrides != null && overrides.getAiTools() != null && !overrides.getAiTools().isEmpty()) {
            tools = overrides.getAiTools();
        } else if (agent != null) {
            tools = agent.getAiTools();
        } else {
            return Collections.emptyList();
        }

        tools = withSkillTools(tools, agentSkills);
        tools = withClientTools(tools, clientToolNames);

        List<String> excluded = overrides != null ? overrides.getExcludedToolNames() : Collections.emptyList();
        if (excluded == null || excluded.isEmpty()) {
            return tools;
        }

        return tools.stream()
                .filter(tool -> {
                    String name = toolName(tool);
                    return name == null || !excluded.contains(name);
                })
                .collect(Collectors.toList());
    }

    /**
     * The client tools the client application says it runs with this prompt: {@code clientTools} in its
     * GENDOX_DESKTOP or GENDOX_CLI context. Saved with the prompt, so a turn resumed with a tool result keeps them. A caller
     * that replaces the system prompt (a sub-agent) runs in Gendox, with no client, and gets none.
     */
    // package-private for tests
    List<String> clientToolNames(Message prompt, @Nullable CompletionRuntimeOverridesDTO overrides) {
        if (hasSystemPromptOverride(overrides)) {
            return List.of();
        }
        return localClientContext(prompt)
                .map(value -> {
                    try {
                        JsonNode names = objectMapper.readTree(value).path("clientTools");
                        List<String> result = new ArrayList<>();
                        names.forEach(name -> result.add(name.asText()));
                        return result;
                    } catch (JacksonException e) {
                        logger.warn("Could not read the client tools of a desktop context: {}", e.getMessage());
                        return List.<String>of();
                    }
                })
                .orElse(List.of());
    }

    /**
     * The system client tools the client runs. Their names are reserved: an agent tool of the same name (one
     * added by hand before they existed) is never offered, so a client that cannot run it never waits for it.
     */
    private List<AiTools> withClientTools(List<AiTools> tools, List<String> clientToolNames) {
        List<AiTools> withClientTools = tools.stream()
                .filter(tool -> !ClientTools.isClientTool(toolName(tool)))
                .collect(Collectors.toCollection(ArrayList::new));
        withClientTools.addAll(ClientTools.toolsFor(clientToolNames));
        return withClientTools;
    }

    /** The function name in a tool's JSON schema, or null when the schema can't be read. */
    public String toolName(AiTools tool) {
        try {
            return objectMapper.readTree(tool.getJsonSchema()).path("name").asText();
        } catch (JacksonException e) {
            logger.warn("Could not parse tool JSON schema; keeping tool. Error: {}", e.getMessage());
            return null;
        }
    }

    /**
     * An agent with skills also gets read_skill and the tools its skills list in {@code allowed-tools},
     * each defined by its AI_TOOL_EXAMPLES row. None of them is stored on the agent: they are here only while a skill brings them, and an agent
     * tool of the same name wins. Never changes the agent's own (managed) list.
     */
    private List<AiTools> withSkillTools(List<AiTools> tools, List<AgentSkill> agentSkills) {
        List<String> skillToolNames = skillService.chatToolNames(agentSkills);
        if (skillToolNames.isEmpty()) {
            return tools;
        }
        Set<String> agentToolNames = tools.stream().map(this::toolName).collect(Collectors.toSet());
        Map<String, JsonNode> examples = typeService.getToolExampleDefinitions();
        List<AiTools> withSkillTools = new ArrayList<>(tools);
        for (String name : skillToolNames) {
            if (agentToolNames.contains(name)) {
                continue;
            }
            // the tool's example row, as the agent's own tools get it; read_skill has none
            Optional<String> definition = examples.containsKey(name)
                    ? Optional.of(examples.get(name).toString())
                    : aiToolRegistry.getDefinition(name);
            definition.ifPresent(json -> withSkillTools.add(AiTools.builder()
                    .type("function")
                    .jsonSchema(json)
                    .build()));
        }
        return withSkillTools;
    }

    private static boolean hasSystemPromptOverride(@Nullable CompletionRuntimeOverridesDTO overrides) {
        return overrides != null && overrides.getSystemPrompt() != null && !overrides.getSystemPrompt().isBlank();
    }

    /**
     * The skills a completion gets: every skill of the agent, in chats and task runs alike, plus the
     * contextual system skills, including the desktop skill for a desktop prompt. A caller that replaces the system prompt
     * (a sub-agent) speaks as someone else and gets none.
     */
    // package-private for tests
    List<AgentSkill> skillsFor(@Nullable ProjectAgent agent, Message prompt, @Nullable CompletionRuntimeOverridesDTO overrides) {
        if (agent == null || hasSystemPromptOverride(overrides)) {
            return List.of();
        }
        return skillService.getCompletionSkills(agent.getId(), prompt);
    }

    /**
     * The skills header goes at the end of the system prompt, never into a message: the system
     * prompt is sent with every request anyway, and an unchanged header keeps the prefix cacheable.
     */
    // package-private for tests
    String appendSkillsHeader(String systemPrompt, List<AgentSkill> agentSkills) {
        String header = skillService.buildSkillsHeader(agentSkills);
        if (header == null) {
            return systemPrompt;
        }
        return systemPrompt + "\n\n" + header;
    }

    // Fixed text after the system prompt, so it stays in the cacheable prefix too
    private static String appendInstructions(String systemPrompt, @Nullable CompletionRuntimeOverridesDTO overrides) {
        if (overrides == null || overrides.getInstructions() == null) {
            return systemPrompt;
        }
        return systemPrompt + "\n\n" + overrides.getInstructions();
    }

    private String resolveSystemPrompt(@Nullable ProjectAgent agent,
                                       @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        if (overrides != null && overrides.getSystemPrompt() != null && !overrides.getSystemPrompt().isBlank()) {
            return overrides.getSystemPrompt();
        }
        if (agent != null && agent.getAgentBehavior() != null) {
            return agent.getAgentBehavior();
        }
        throw missingOverrideException("systemPrompt");
    }

    private AiModel resolveCompletionModel(@Nullable ProjectAgent agent,
                                           @Nullable CompletionRuntimeOverridesDTO overrides,
                                           UUID organizationId) throws GendoxException {
        if (overrides != null && overrides.getCompletionModelName() != null && !overrides.getCompletionModelName().isBlank()) {
            return aiModelService.getByName(overrides.getCompletionModelName(), organizationId);
        }
        if (agent != null && agent.getCompletionModel() != null) {
            return agent.getCompletionModel();
        }
        throw missingOverrideException("completionModelName");
    }

    private String resolveCompletionApiKey(@Nullable ProjectAgent agent,
                                           @Nullable CompletionRuntimeOverridesDTO overrides,
                                           AiModel completionModel,
                                           UUID organizationId) throws GendoxException {
        if (overrides != null && overrides.getCompletionApiKey() != null && !overrides.getCompletionApiKey().isBlank()) {
            return overrides.getCompletionApiKey();
        }
        return embeddingService.getApiKey(organizationId, completionModel);
    }

    private Long resolveMaxTokens(@Nullable ProjectAgent agent,
                                  @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        if (overrides != null && overrides.getMaxTokens() != null) {
            return overrides.getMaxTokens();
        }
        if (agent != null && agent.getMaxToken() != null) {
            return agent.getMaxToken();
        }
        throw missingOverrideException("maxTokens");


    }

    /**
     * The agent's max_token is set for chat answers, and an artifact does not fit in it: a completion
     * that may write one gets at least min-output-tokens. A higher setting of the agent stays.
     */
    // package-private for tests
    Long withArtifactOutputFloor(Long maxTokens, List<AiTools> tools) {
        boolean writesArtifacts = tools.stream()
                .map(this::toolName)
                .anyMatch(ARTIFACT_WRITING_TOOLS::contains);
        if (!writesArtifacts || maxTokens >= minArtifactOutputTokens) {
            return maxTokens;
        }
        return minArtifactOutputTokens;
    }

    /**
     * The artifact tools stay only when the organization's plan includes artifacts. Without them the
     * agent cannot write one, even with the artifacts skill, and the output floor is not raised.
     * The plan is read only when an artifact tool is offered at all.
     */
    // package-private for tests
    List<AiTools> withArtifactToolsIfPlanAllows(List<AiTools> tools, UUID organizationId) {
        boolean offersArtifactTools = tools.stream()
                .map(this::toolName)
                .anyMatch(ARTIFACT_TOOLS::contains);
        if (!offersArtifactTools || subscriptionValidationService.canUseArtifacts(organizationId)) {
            return tools;
        }
        return tools.stream()
                .filter(tool -> !ARTIFACT_TOOLS.contains(toolName(tool)))
                .collect(Collectors.toList());
    }

    /**
     * No stored-artifact tools in a public thread, where anyone who knows it may write: see
     * ArtifactService.artifactsAllowedIn. A widget stays: it stores nothing and reaches no data.
     * Asked only when such a tool is offered at all.
     */
    // package-private for tests
    List<AiTools> withoutArtifactToolsInPublicThreads(List<AiTools> tools, @Nullable UUID threadId) {
        boolean offersStoredArtifactTools = tools.stream()
                .map(this::toolName)
                .anyMatch(STORED_ARTIFACT_TOOLS::contains);
        if (!offersStoredArtifactTools || threadId == null || artifactService.artifactsAllowedIn(threadId)) {
            return tools;
        }
        return tools.stream()
                .filter(tool -> !STORED_ARTIFACT_TOOLS.contains(toolName(tool)))
                .collect(Collectors.toList());
    }

    /**
     * web_search and web_page_read for an agent with web search on, in the channels of {@link #WEB_SEARCH_CHANNELS},
     * each when there is a key for it. An agent that lists one of them among its own tools keeps it everywhere.
     */
    // package-private for tests
    List<AiTools> withWebTools(List<AiTools> tools, @Nullable ProjectAgent agent, Channel channel,
                               UUID organizationId) throws GendoxException {
        if (agent == null || !Boolean.TRUE.equals(agent.getWebSearchEnabled()) || !WEB_SEARCH_CHANNELS.contains(channel)) {
            return tools;
        }
        List<AiTools> withWebTools = new ArrayList<>(tools);
        if (webSearchService.isAvailable(organizationId, agent.getWebSearchProvider())) {
            addBuiltInTool(withWebTools, WebSearchTool.TOOL_NAME);
        }
        if (webSearchService.canReadPages(organizationId)) {
            addBuiltInTool(withWebTools, WebPageReadTool.TOOL_NAME);
        }
        return withWebTools;
    }

    // a tool the agent already has is not added twice
    private void addBuiltInTool(List<AiTools> tools, String name) {
        if (tools.stream().map(this::toolName).anyMatch(name::equals)) {
            return;
        }
        aiToolRegistry.getDefinition(name).ifPresent(json -> tools.add(AiTools.builder()
                .type("function")
                .jsonSchema(json)
                .build()));
    }

    /**
     * The context of the client that runs tools on the user's computer: the CLI's or the desktop app's. The CLI
     * also sends the desktop's, for servers that know only that one; its own comes first.
     */
    private Optional<String> localClientContext(Message prompt) {
        return messageLocalContextService.contextValue(prompt, SkillService.GENDOX_CLI_CONTEXT)
                .or(() -> messageLocalContextService.contextValue(prompt, SkillService.GENDOX_DESKTOP_CONTEXT));
    }

    // A client that approves a call does not automatically become the executor of the resumed turn.
    List<AiTools> toolsForChannel(List<AiTools> tools, Channel channel) {
        if (WIDGET_CHANNELS.contains(channel)) return tools;
        return tools.stream().filter(tool -> {
            String name = toolName(tool);
            if (ShowWidgetTool.NAME.equals(name)) return false;
            return channel != Channel.UNATTENDED || tool instanceof AiToolRegistry.BoundTool || aiToolRegistry.supports(name);
        }).toList();
    }

    // package-private for tests
    Channel channelOf(Message prompt) {
        // a public thread is a visitor's who is not signed in, and only the widget lets one chat
        if (messageLocalContextService.contextValue(prompt, GENDOX_WIDGET_CONTEXT).isPresent()
                || (prompt.getThreadId() != null && chatThreadRepository.existsByIdAndPublicThreadIsTrue(prompt.getThreadId()))) {
            return Channel.WIDGET;
        }
        if (prompt.getLocalContexts() != null && prompt.getLocalContexts().stream()
                .anyMatch(context -> AutomationWorker.CONTEXT.equals(context.getContextTypeName()))) {
            return Channel.UNATTENDED;
        }
        // before the desktop: the CLI also sends the desktop's context, for servers that know only that one
        if (messageLocalContextService.contextValue(prompt, SkillService.GENDOX_CLI_CONTEXT).isPresent()) {
            return Channel.CLI;
        }
        if (messageLocalContextService.contextValue(prompt, SkillService.GENDOX_DESKTOP_CONTEXT).isPresent()) {
            return Channel.DESKTOP;
        }
        if (SecurityContextHolder.getContext().getAuthentication() instanceof ApiKeyAuthenticationToken) {
            return Channel.API;
        }
        return Channel.APP;
    }

    private Double resolveTemperature(@Nullable ProjectAgent agent,
                                      @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        if (overrides != null && overrides.getTemperature() != null) {
            return overrides.getTemperature();
        }
        if (agent != null && agent.getTemperature() != null) {
            return agent.getTemperature();
        }
        throw missingOverrideException("temperature");
    }

    private Double resolveTopP(@Nullable ProjectAgent agent,
                               @Nullable CompletionRuntimeOverridesDTO overrides) throws GendoxException {
        if (overrides != null && overrides.getTopP() != null) {
            return overrides.getTopP();
        }
        if (agent != null && agent.getTopP() != null) {
            return agent.getTopP();
        }
        throw missingOverrideException("topP");
    }

    /**
     * Optional, unlike the other params: null means "use the model's default".
     */
    @Nullable
    private String resolveReasoningEffort(@Nullable ProjectAgent agent,
                                          @Nullable CompletionRuntimeOverridesDTO overrides) {
        if (overrides != null && overrides.getReasoningEffort() != null) {
            return overrides.getReasoningEffort();
        }
        if (agent != null && agent.getReasoningEffort() != null) {
            return agent.getReasoningEffort();
        }
        return null;
    }

    private GendoxException missingOverrideException(String fieldName) {
        return new GendoxException("COMPLETION_RUNTIME_OVERRIDE_REQUIRED",
                "Missing required completion runtime value: " + fieldName,
                HttpStatus.BAD_REQUEST);
    }

    private String convertToAiModelTextQuestion(Message message, List<DocumentInstanceSectionDTO> nearestSections, ProjectAgent agent) throws GendoxException {

        // TODO investigate if we want to split the context and question
        //  to 2 different messages with role: "contextProvider" and role: "user"

        // take the types name
        Template agentSectionTemplate = templateRepository.findByIdIs(agent.getSectionTemplateId());
        Template agentChatTemplate = templateRepository.findByIdIs(agent.getChatTemplateId());

        // Prefer the document's own title; fall back to deriving a name from the remote URL when the title is missing
        List<String> documentTitles = nearestSections.stream()
                .map(section -> {
                    String title = section.getDocumentInstanceDTO().getTitle();
                    return Strings.isNotBlank(title)
                            ? title
                            : documentUtils.extractDocumentNameFromUrl(section.getDocumentInstanceDTO().getRemoteUrl());
                })
                .toList();

        // run sectionTemplate
        SectionTemplateAuthor sectionTemplateAuthor = new SectionTemplateAuthor();

        String sectionValues = sectionTemplateAuthor.sectionValues(nearestSections, agentSectionTemplate.getText(), documentTitles);

        // run chatTemplate
        ChatTemplateAuthor chatTemplateAuthor = new ChatTemplateAuthor();

        // the files attached to the conversation, and the artifacts it was opened on, listed: never their content
        String question = chatTemplateAuthor.chatTemplate(message, sectionValues, agentChatTemplate.getText(),
                messageLocalContextService.getThreadFiles(message),
                message.getThreadId() == null ? null : artifactService.openedArtifactsListing(message.getThreadId()));


        return question;


    }
}
