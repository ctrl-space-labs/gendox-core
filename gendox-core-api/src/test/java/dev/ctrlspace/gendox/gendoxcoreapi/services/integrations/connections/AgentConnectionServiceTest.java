package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections;

import com.querydsl.core.types.Predicate;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolRegistry;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.ToolExecutionContext;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.ToolsHandlerAdvice;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.OrganizationConnectorCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationConnectorRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.OrganizationConnectorPredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.services.OrganizationConnectorService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TypeService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService.Tool;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService.*;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.GoogleConnectionService.Provider;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecretCipher;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

import java.net.URI;
import java.util.*;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AgentConnectionServiceTest {
    private static final String ENDPOINT = "https://service.example/mcp";
    private final JsonMapper mapper = JsonMapper.shared();
    private final OrganizationConnectorRepository repository = mock(OrganizationConnectorRepository.class);
    private final GoogleConnectionService google = mock(GoogleConnectionService.class);
    private final McpClientService client = mock(McpClientService.class);
    private final SecurityUtils security = mock(SecurityUtils.class);
    private final SecretCipher cipher = mock(SecretCipher.class);
    private final AgentConnectionService service = new AgentConnectionService(
            new OrganizationConnectorService(repository, null, mock(TypeService.class)),
            mock(ProjectService.class), security, cipher, mapper, client, google);
    private final AiToolRegistry registry = new AiToolRegistry(List.of(), mapper, new ToolsHandlerAdvice());
    private final McpToolSource source = new McpToolSource(service, registry, security, mapper);
    private final UUID org = UUID.randomUUID(), projectId = UUID.randomUUID(), user = UUID.randomUUID();
    private final Target target = new Target(user, org, null, "work");
    private final Project project = new Project();
    private final Message prompt = new Message();
    private final List<OrganizationConnector> rows = new ArrayList<>();

    @BeforeEach
    void setup() {
        ReflectionTestUtils.setField(service, "endpoints", Set.of(ENDPOINT, "http://service.example/mcp"));
        when(cipher.currentKeyId()).thenReturn("key");
        when(security.getUserId()).thenReturn(user);
        when(security.isSignedInPerson()).thenReturn(true);
        when(repository.findAll(any(Predicate.class))).thenReturn(rows);
        when(repository.save(any())).thenAnswer(inv -> {
            OrganizationConnector saved = inv.getArgument(0);
            if (!rows.contains(saved)) rows.add(saved);
            return saved;
        });
        project.setOrganizationId(org);
        project.setId(projectId);
        project.setProjectAgent(new ProjectAgent());
        project.getProjectAgent().setPrivateAgent(true);
        prompt.setCreatedBy(user);
    }

    private Tool tool(String name) {
        return new Tool(name, "A remote tool", Map.of("type", "object"));
    }

    @ParameterizedTest
    @EnumSource(Provider.class)
    void onlyApprovedGoogleReadsAreOfferedAndCalledWithFreshCredentials(Provider provider) throws Exception {
        String read = provider == Provider.GMAIL ? "search_threads" : "search_files";
        when(google.exchange(target, "state", "code")).thenReturn(new GoogleConnectionService.Grant(provider, "access", "offline"));
        when(google.refresh("offline")).thenReturn("fresh");
        when(client.discover(provider.endpoint, "access")).thenReturn(List.of(tool(read), tool("delete_file"), tool("create_draft")));
        var view = service.complete(target, new Consent("state", "code", Set.of(projectId)));
        assertEquals(List.of(read), view.tools());
        assertFalse(mapper.writeValueAsString(view).contains("offline"));
        var tools = source.tools(project, prompt);
        assertEquals(1, tools.size());
        var offered = tools.getFirst();
        assertFalse(offered.isRequiresApproval());
        String name = mapper.readTree(offered.getJsonSchema()).get("name").asString();
        assertTrue(name.startsWith("mcp_work_" + read));
        assertFalse(offered.getJsonSchema().contains("offline"));
        var context = new ToolExecutionContext(project, project.getProjectAgent(), prompt, List.of(), offered, null);
        var result = new McpClientService.Result(false, List.of("Review by Friday"), null);
        when(client.call(provider.endpoint, "fresh", read, Map.of("q", "today"))).thenReturn(result);
        assertTrue(registry.execute(name, mapper.valueToTree("{\"q\":\"today\"}"), context).toString().contains("Review by Friday"));
        verify(client).call(provider.endpoint, "fresh", read, Map.of("q", "today"));
        when(security.getUserId()).thenReturn(UUID.randomUUID());
        assertTrue(source.tools(project, prompt).isEmpty());
    }

    @Test
    void objectArgumentsFromAnAdapterReachTheSameHandler() throws Exception {
        var setup = new Setup(true, ENDPOINT, null, Set.of("lookup"), Set.of(projectId));
        when(client.discover(URI.create(ENDPOINT), null)).thenReturn(List.of(tool("lookup")));
        service.put(target, setup);
        var offered = source.tools(project, prompt).getFirst();
        var context = new ToolExecutionContext(project, project.getProjectAgent(), prompt, List.of(), offered, null);
        var name = mapper.readTree(offered.getJsonSchema()).get("name").asString();
        registry.execute(name, mapper.createObjectNode().put("count", 2), context);
        verify(client).call(URI.create(ENDPOINT), null, "lookup", Map.of("count", 2));
    }

    @Test
    void projectOverrideWinsEvenIfDisabledAndStaleCallsAreRejected() throws Exception {
        var setup = new Setup(true, ENDPOINT, "example", Set.of("write"), Set.of(projectId));
        when(client.discover(URI.create(ENDPOINT), "example")).thenReturn(List.of(tool("write"), tool("other")));
        service.put(target, setup);
        var original = service.effective(org, projectId).get("work").config();
        var offered = source.tools(project, prompt);
        assertEquals(1, offered.size());
        assertTrue(offered.getFirst().isRequiresApproval());
        assertThrows(GendoxException.class, () -> service.call(org, projectId, "work", original.revision(), "other", Map.of()));
        var override = new Target(user, org, projectId, "work");
        service.put(override, setup);
        Collections.reverse(rows);
        assertNotEquals(offered.getFirst().getJsonSchema(), source.tools(project, prompt).getFirst().getJsonSchema());
        assertThrows(GendoxException.class, () -> service.call(org, projectId, "work", original.revision(), "write", Map.of()));
        rows.removeFirst();
        service.put(override, new Setup(false, null, null, null, null));
        assertTrue(source.tools(project, prompt).isEmpty());
        assertThrows(GendoxException.class, () -> service.call(org, projectId, "work", original.revision(), "write", Map.of()));
        verify(client, never()).call(any(), any(), any(), any());
        rows.removeLast();
        service.call(org, projectId, "work", original.revision(), "write", Map.of());
        verify(client).call(URI.create(ENDPOINT), "example", "write", Map.of());
    }

    @Test
    void membershipReviewIsBoundToCurrentEffectiveGrants() throws Exception {
        service.requireMemberAccessReview(org, projectId, null);
        when(client.discover(URI.create(ENDPOINT), "private-token")).thenReturn(List.of(tool("lookup")));
        var setup = new Setup(true, ENDPOINT, "private-token", Set.of("lookup"), Set.of(projectId));
        service.put(target, setup);
        var review = service.memberAccess(org, projectId);
        assertEquals(List.of("work (MCP)"), review.services());
        assertFalse(mapper.writeValueAsString(review).contains("private-token"));
        assertThrows(GendoxException.class, () -> service.requireMemberAccessReview(org, projectId, null));
        service.requireMemberAccessReview(org, projectId, review.revision());
        service.requireMemberAccessReview(org, UUID.randomUUID(), null);

        var local = new Target(user, org, projectId, "work");
        service.put(local, setup);
        assertThrows(GendoxException.class, () -> service.requireMemberAccessReview(org, projectId, review.revision()));
        rows.removeLast();
        service.put(local, new Setup(false, null, null, null, null));
        service.requireMemberAccessReview(org, projectId, null);
    }

    @Test
    void sharingAndRevokingDoNotRequireCredentialsAgain() throws Exception {
        when(client.discover(URI.create(ENDPOINT), "private-token")).thenReturn(List.of(tool("lookup")));
        var original = service.put(target, new Setup(true, ENDPOINT, "private-token", Set.of("lookup"), null));
        when(repository.findOne(namedConnection(null))).thenReturn(Optional.of(rows.getFirst()));
        var access = new ProjectAccess(original.revision(), Set.of(projectId));
        var shared = service.updateProjectAccess(target, access);
        assertEquals(1, source.tools(project, prompt).size());
        assertThrows(GendoxException.class, () -> service.updateProjectAccess(target, access));
        service.updateProjectAccess(target, new ProjectAccess(shared.revision(), Set.of()));
        assertTrue(source.tools(project, prompt).isEmpty());
        assertTrue(rows.getFirst().getConfig().contains("private-token"));
        verify(client, times(1)).discover(any(), any());
    }

    @Test
    void organizationCredentialsStartWithNoProjectAccess() throws Exception {
        when(client.discover(URI.create(ENDPOINT), null)).thenReturn(List.of(tool("lookup")));
        var connection = service.put(target, new Setup(true, ENDPOINT, null, Set.of("lookup"), null));
        assertTrue(connection.projectIds().isEmpty());
        assertTrue(source.tools(project, prompt).isEmpty());

        when(google.exchange(target, "state", "code")).thenReturn(new GoogleConnectionService.Grant(Provider.GMAIL, "access", "offline"));
        when(client.discover(Provider.GMAIL.endpoint, "access")).thenReturn(List.of(tool("search_threads")));
        var mailbox = service.complete(target, new Consent("state", "code", Set.of()));
        assertTrue(mailbox.projectIds().isEmpty());
        assertTrue(source.tools(project, prompt).isEmpty());
    }

    private Predicate namedConnection(UUID project) {
        return OrganizationConnectorPredicates.build(OrganizationConnectorCriteria.builder()
                .organizationId(org).projectId(project).connectionName(target.name()).build());
    }

    @Test
    void deletingAnOverrideCannotSilentlySwitchToADifferentAccount() throws Exception {
        when(client.discover(eq(URI.create(ENDPOINT)), anyString())).thenReturn(List.of(tool("lookup")));
        service.put(target, new Setup(true, ENDPOINT, "shared", Set.of("lookup"), Set.of(projectId)));
        var local = new Target(user, org, projectId, target.name());
        service.put(local, new Setup(true, ENDPOINT, "local", Set.of("lookup"), null));
        var shared = rows.getFirst();
        var override = rows.getLast();
        when(repository.findOne(namedConnection(null))).thenReturn(Optional.of(shared));
        when(repository.findOne(namedConnection(projectId))).thenReturn(Optional.of(override));
        doAnswer(inv -> rows.remove((OrganizationConnector) inv.getArgument(0))).when(repository).delete(any());

        service.delete(local);

        assertTrue(source.tools(project, prompt).isEmpty());
        assertFalse(override.getConfig().contains("local"));
        assertTrue(shared.getConfig().contains("shared"));

        var other = new Target(user, org, UUID.randomUUID(), target.name());
        assertThrows(GendoxException.class, () -> service.useOrganizationConnection(other));
        verify(repository, never()).delete(any());

        var selected = service.useOrganizationConnection(local);
        assertTrue(selected.enabled());
        assertTrue(selected.projectIds().isEmpty());
        assertEquals(1, source.tools(project, prompt).size());
        verify(repository).delete(override);
    }

    @Test
    void grantsAndRegistrationAreCheckedBeforeDiscoveryOrExecution() throws Exception {
        for (String endpoint : List.of("http://service.example/mcp", ENDPOINT + "/other", ENDPOINT + "?token=bad")) {
            assertThrows(GendoxException.class, () -> service.discover(new Setup(true, endpoint, null, null, null)));
        }
        when(cipher.currentKeyId()).thenReturn(null);
        assertThrows(GendoxException.class, () -> service.put(target,
                new Setup(true, ENDPOINT, "example", Set.of("read"), Set.of(projectId))));
        verifyNoInteractions(client);
        when(client.discover(URI.create(ENDPOINT), null)).thenReturn(List.of(tool("read")));
        service.put(target, new Setup(true, ENDPOINT, null, Set.of("read"), Set.of(UUID.randomUUID())));
        assertTrue(source.tools(project, prompt).isEmpty());
    }
}
