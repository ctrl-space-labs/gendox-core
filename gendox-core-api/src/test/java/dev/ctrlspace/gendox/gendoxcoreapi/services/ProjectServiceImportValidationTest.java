package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.authentication.AuthenticationService;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.AgentDefinitionConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.ProjectAgentConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.ProjectConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxRuntimeException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationPlan;
import dev.ctrlspace.gendox.gendoxcoreapi.model.SubscriptionPlan;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.AgentDefinitionDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ProjectDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.ProjectAgentRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.ProjectRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TemplateRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch.WebSearchService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.skills.SkillMarkdownParser;
import dev.ctrlspace.gendox.gendoxcoreapi.services.skills.SkillService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class ProjectServiceImportValidationTest {

    private final UUID organizationId = UUID.randomUUID();
    private final AuthenticationService authentication = mock(AuthenticationService.class);
    private final ProjectAgentRepository agents = mock(ProjectAgentRepository.class);
    private final ProjectRepository projects = mock(ProjectRepository.class);
    private final AiModelService models = mock(AiModelService.class);
    private final SubscriptionAiModelTierService tiers = mock(SubscriptionAiModelTierService.class);
    private final OrganizationPlanService plans = mock(OrganizationPlanService.class);
    private final TypeService types = mock(TypeService.class);
    private final TemplateRepository templates = mock(TemplateRepository.class);
    private final SkillService skills = mock(SkillService.class);
    private final WebSearchService webSearch = mock(WebSearchService.class);
    private final SubscriptionValidationService subscriptions = mock(SubscriptionValidationService.class);
    private ProjectService service;

    @BeforeEach
    void setUp() throws Exception {
        Type tier = new Type();
        tier.setId(1L);
        AiModel model = new AiModel();
        model.setName("available-model");
        model.setIsActive(true);
        model.setModelTierType(tier);
        when(models.getByName(anyString())).thenReturn(model);
        when(models.getByName(anyString(), eq(organizationId))).thenReturn(model);
        when(tiers.hasAccessToModelTier(any(), any())).thenReturn(true);
        SubscriptionPlan subscription = new SubscriptionPlan();
        subscription.setId(UUID.randomUUID());
        OrganizationPlan plan = new OrganizationPlan();
        plan.setSubscriptionPlan(subscription);
        when(plans.getActiveOrganizationPlan(organizationId)).thenReturn(plan);
        when(types.getDocumentSplitterTypeByName(any())).thenReturn(new Type());
        when(templates.findIdByIsDefaultTrueAndTemplateTypeName(anyString())).thenReturn(UUID.randomUUID());
        when(skills.parse(any())).thenAnswer(invocation -> SkillMarkdownParser.parse(invocation.getArgument(0)));
        when(webSearch.getProviderNames()).thenReturn(Set.of("MOCK"));
        when(subscriptions.canCreateProjects(organizationId)).thenReturn(true);

        ProjectAgentService agentService = new ProjectAgentService(authentication, agents, types, templates,
                mock(UserService.class), models, null, tiers, plans, null, skills, webSearch);
        agentService.setSecurityUtils(mock(SecurityUtils.class));
        service = new ProjectService(projects, agentService, new ProjectConverter(new ProjectAgentConverter()),
                mock(ProjectMemberService.class), mock(UserOrganizationService.class), types, null, subscriptions,
                new AgentDefinitionConverter(JsonMapper.shared(), types));
    }

    private void importDefinition(AgentDefinitionDTO definition) throws Exception {
        service.createProject(ProjectDTO.builder().organizationId(organizationId).name("Imported agent").build(),
                definition, UUID.randomUUID().toString());
    }

    private void assertNothingCreated() {
        verifyNoInteractions(authentication, agents, projects);
    }

    @Test
    void anUnknownModelIsRejectedBeforeCreatingAnAccount() throws Exception {
        when(models.getByName("unknown", organizationId)).thenThrow(
                new GendoxException("AI_MODEL_NOT_FOUND", "Unknown model", HttpStatus.NOT_FOUND));
        AgentDefinitionDTO definition = AgentDefinitionDTO.builder()
                .models(AgentDefinitionDTO.Models.builder().completion("unknown").build()).build();

        assertEquals("AI_MODEL_NOT_FOUND", assertThrows(GendoxException.class,
                () -> importDefinition(definition)).getErrorCode());
        assertNothingCreated();
    }

    @Test
    void anUnavailableModelTierIsRejectedBeforeCreatingAnAccount() {
        when(tiers.hasAccessToModelTier(any(), any())).thenReturn(false);

        assertEquals("NO_ACCESS_TO_COMPLETION_MODEL", assertThrows(GendoxException.class,
                () -> importDefinition(new AgentDefinitionDTO())).getErrorCode());
        assertNothingCreated();
    }

    @Test
    void invalidSettingsAreRejectedBeforeCreatingAnAccount() {
        AgentDefinitionDTO definition = AgentDefinitionDTO.builder()
                .settings(AgentDefinitionDTO.Settings.builder().searchMode("invalid").build()).build();

        assertEquals("INVALID_ADVANCED_SEARCH_MODE", assertThrows(GendoxRuntimeException.class,
                () -> importDefinition(definition)).getMessageCode());
        assertNothingCreated();
    }

    @Test
    void restrictedChatSettingsAreRejectedBeforeCreatingAnAccount() throws Exception {
        AgentDefinitionDTO definition = new AgentDefinitionConverter(JsonMapper.shared(), types)
                .read("{\"name\":\"Imported agent\",\"chatSettings\":{\"branding\":\"NONE\"}}", "application/json");

        assertEquals("BRANDING_NOT_IN_PLAN", assertThrows(GendoxRuntimeException.class,
                () -> importDefinition(definition)).getMessageCode());
        assertNothingCreated();
    }

    @Test
    void invalidToolsAreRejectedBeforeCreatingAnAccount() {
        AgentDefinitionDTO definition = AgentDefinitionDTO.builder().tools(List.of(
                AgentDefinitionDTO.ToolDefinition.builder().execution("invalid").build())).build();

        assertEquals("INVALID_TOOL_EXECUTION", assertThrows(GendoxRuntimeException.class,
                () -> importDefinition(definition)).getMessageCode());
        assertNothingCreated();
    }

    @Test
    void invalidSkillsAreRejectedBeforeCreatingAnAccount() {
        AgentDefinitionDTO definition = AgentDefinitionDTO.builder().skills(List.of(
                AgentDefinitionDTO.SkillDefinition.builder().content("No front matter").build())).build();

        assertEquals("SKILL_FRONT_MATTER_MISSING", assertThrows(GendoxException.class,
                () -> importDefinition(definition)).getErrorCode());
        assertNothingCreated();
    }

    @Test
    void aValidDefinitionReachesAccountCreation() throws Exception {
        when(authentication.createUser(any(), isNull(), eq(true), eq(false))).thenThrow(
                new GendoxException("IDENTITY_REACHED", "Account creation reached", HttpStatus.BAD_GATEWAY));

        assertEquals("IDENTITY_REACHED", assertThrows(GendoxException.class,
                () -> importDefinition(new AgentDefinitionDTO())).getErrorCode());
        verify(authentication).createUser(any(), isNull(), eq(true), eq(false));
    }
}
