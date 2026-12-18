package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationConnector;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.OrganizationConnectorService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService.Tool;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.GoogleConnectionService.Provider;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecretCipher;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.*;

import static org.apache.commons.codec.digest.DigestUtils.sha256Hex;

@Service
@RequiredArgsConstructor
public class AgentConnectionService {
    public record Target(UUID userId, UUID organizationId, UUID projectId, String name) {}
    public record Setup(Boolean enabled, String endpoint, String bearer, Set<String> tools, Set<UUID> projectIds) {}
    public record Consent(String state, String code, Set<UUID> projectIds) {}
    public record ProjectAccess(UUID revision, Set<UUID> projectIds) {}
    public record MemberAccess(List<String> services, String revision) {}
    public record View(String name, UUID projectId, boolean enabled, String provider, List<String> tools, Set<UUID> projectIds, UUID revision) {}
    record Config(UUID revision, Provider google, String endpoint, String credential, List<Tool> tools, Set<UUID> projectIds) {
        Config {
            projectIds = projectIds == null ? Set.of() : Set.copyOf(projectIds);
        }

        // Only the curated Google read tools are allowed to run unattended.
        boolean requiresApproval() { return google == null; }
    }
    record Connection(String name, UUID projectId, boolean enabled, Config config) {
        String provider() {
            return config.google() == null ? "MCP" : config.google().name();
        }

        View view(boolean organization) {
            return new View(name, projectId, enabled, provider(),
                    config.tools().stream().map(Tool::name).toList(), organization ? config.projectIds() : Set.of(), organization ? config.revision() : null);
        }
    }

    private final OrganizationConnectorService connectors;
    private final ProjectService projects;
    private final SecurityUtils security;
    private final SecretCipher cipher;
    private final ObjectMapper mapper;
    private final McpClientService mcp;
    private final GoogleConnectionService google;

    @Value("${gendox.mcp.endpoints:}")
    private Set<String> endpoints;

    public Target target(UUID org, UUID project, String name) throws GendoxException {
        if (project != null) projects.validateProjectsBelongToOrganization(List.of(project), org);
        if (name != null && !name.matches("[a-z][a-z0-9_-]{0,47}")) throw invalid("Use a lowercase connection name");
        return new Target(security.getUserId(), org, project, name);
    }

    public List<View> list(Target target) {
        return effective(target.organizationId(), target.projectId()).values().stream()
                .map(c -> c.view(target.projectId() == null)).toList();
    }

    // Only the account labels and a fingerprint of the active grants are needed by an inviter.
    public MemberAccess memberAccess(UUID organizationId, UUID projectId) throws GendoxException {
        projects.validateProjectsBelongToOrganization(List.of(projectId), organizationId);
        var active = effective(organizationId, projectId).values().stream().filter(Connection::enabled).toList();
        if (active.isEmpty()) return new MemberAccess(List.of(), null);
        var labels = active.stream().map(c -> c.name() + " (" + c.provider() + ")").toList();
        var revisions = active.stream().map(c -> c.config().revision()).toList();
        return new MemberAccess(labels, sha256Hex(organizationId + ":" + projectId + ":" + revisions));
    }

    public void requireMemberAccessReview(UUID organizationId, UUID projectId, String review) throws GendoxException {
        var current = memberAccess(organizationId, projectId);
        if (!Objects.equals(current.revision(), review)) {
            throw new GendoxException("CONNECTION_REVIEW_REQUIRED",
                    "Review the connected services before adding people. Reopen the dialog to refresh the list.",
                    HttpStatus.CONFLICT);
        }
    }

    // A project entry shadows the default in either query order, even when explicitly disabled.
    Map<String, Connection> effective(UUID org, UUID project) {
        Map<String, Connection> connections = new TreeMap<>();
        for (var row : connectors.getConnections(org, project)) {
            var connection = read(row);
            if (row.getProjectId() != null) {
                connections.put(connection.name(), connection);
            } else if (project == null || connection.config().projectIds().contains(project)) {
                connections.putIfAbsent(connection.name(), connection);
            }
        }
        return connections;
    }

    private Connection read(OrganizationConnector row) {
        return new Connection(row.getConnectionName(), row.getProjectId(), row.getActive(),
                mapper.readValue(row.getConfig(), Config.class));
    }

    public List<Tool> discover(Setup setup) throws GendoxException {
        return mcp.discover(registered(setup.endpoint()), setup.bearer());
    }

    public View put(Target target, Setup setup) throws GendoxException {
        if (Boolean.FALSE.equals(setup.enabled())) {
            return disable(target);
        }
        Set<UUID> grants = grants(target, setup.projectIds());
        if (setup.bearer() != null && cipher.currentKeyId() == null) throw invalid("Configure encryption first");
        if (setup.tools() == null || setup.tools().isEmpty() || setup.tools().size() > 32) throw invalid("Select 1 to 32 tools");
        var tools = select(discover(setup), setup.tools());
        if (tools.size() != setup.tools().size()) throw invalid("Unknown tool selection");
        return save(target, true, new Config(UUID.randomUUID(), null, setup.endpoint(), setup.bearer(), tools, grants));
    }

    public View complete(Target target, Consent consent) throws GendoxException {
        Set<UUID> grants = grants(target, consent.projectIds());
        var grant = google.exchange(target, consent.state(), consent.code());
        Provider provider = grant.provider();
        var tools = select(mcp.discover(provider.endpoint, grant.access()), provider.reads);
        return save(target, true, new Config(UUID.randomUUID(), provider, null, grant.refresh(), tools, grants));
    }

    private List<Tool> select(List<Tool> catalog, Set<String> names) throws GendoxException {
        var tools = catalog.stream().filter(t -> names.contains(t.name())).toList();
        if (tools.isEmpty() || tools.stream().map(Tool::name).distinct().count() != tools.size()
                || tools.stream().anyMatch(t -> t.inputSchema() == null || !"object".equals(t.inputSchema().get("type")))) {
            throw invalid("No matching tools or invalid catalog");
        }
        return tools;
    }

    private Set<UUID> grants(Target target, Set<UUID> ids) throws GendoxException {
        if (target.projectId() != null || ids == null || ids.isEmpty()) return Set.of();
        projects.validateProjectsBelongToOrganization(ids, target.organizationId());
        return ids;
    }

    private View save(Target target, boolean enabled, Config config) throws GendoxException {
        var row = connectors.upsertConnection(target.organizationId(), target.projectId(), target.name(),
                enabled, mapper.writeValueAsString(config));
        return read(row).view(target.projectId() == null);
    }

    // Changing project grants must not require the administrator to re-enter the account credentials.
    @Transactional(isolation = Isolation.REPEATABLE_READ)
    public View updateProjectAccess(Target target, ProjectAccess access) throws GendoxException {
        if (target.projectId() != null || access.projectIds() == null) throw invalid("Select project access");
        var row = connectors.findConnection(target.organizationId(), null, target.name())
                .filter(OrganizationConnector::getActive).orElseThrow(() -> invalid("Connection unavailable"));
        var config = read(row).config();
        if (!config.revision().equals(access.revision())) {
            throw new GendoxException("CONNECTION_CHANGED", "Connection changed. Reload and review access again.", HttpStatus.CONFLICT);
        }
        var updated = new Config(UUID.randomUUID(), config.google(), config.endpoint(), config.credential(),
                config.tools(), grants(target, access.projectIds()));
        row.setConfig(mapper.writeValueAsString(updated));
        return read(row).view(true);
    }

    private View disable(Target target) throws GendoxException {
        return save(target, false, new Config(UUID.randomUUID(), null, null, null, List.of(), Set.of()));
    }

    private Optional<Connection> sharedWithProject(Target target) {
        if (target.projectId() == null) return Optional.empty();
        return connectors.findConnection(target.organizationId(), null, target.name())
                .map(this::read)
                .filter(Connection::enabled)
                .filter(connection -> connection.config().projectIds().contains(target.projectId()));
    }

    public void delete(Target target) throws GendoxException {
        // Removing the project row would switch the agent to another account.
        if (sharedWithProject(target).isPresent()) {
            disable(target);
        } else {
            connectors.deleteConnection(target.organizationId(), target.projectId(), target.name());
        }
    }

    public View useOrganizationConnection(Target target) throws GendoxException {
        var shared = sharedWithProject(target)
                .orElseThrow(() -> invalid("Connection unavailable for this project"));
        connectors.deleteConnection(target.organizationId(), target.projectId(), target.name());
        return shared.view(false);
    }

    McpClientService.Result call(UUID org, UUID project, String name, UUID revision, String tool,
                                 Map<String, Object> arguments) throws GendoxException {
        var current = effective(org, project).get(name);
        if (current == null || !current.enabled() || !revision.equals(current.config().revision())
                || current.config().tools().stream().noneMatch(t -> tool.equals(t.name()))) {
            throw invalid("Tool is no longer available");
        }
        Config config = current.config();
        if (config.google() == null) {
            return mcp.call(registered(config.endpoint()), config.credential(), tool, arguments);
        }
        if (!config.google().reads.contains(tool)) throw invalid("Unavailable Google tool");
        return mcp.call(config.google().endpoint, google.refresh(config.credential()), tool, arguments);
    }

    private URI registered(String endpoint) throws GendoxException {
        if (StringUtils.hasText(endpoint) && endpoints.contains(endpoint)) {
            URI uri;
            try {
                uri = URI.create(endpoint);
            } catch (IllegalArgumentException ex) {
                throw invalid("Invalid registered endpoint");
            }
            if ("https".equals(uri.getScheme()) && uri.getHost() != null && uri.getUserInfo() == null
                    && uri.getQuery() == null && uri.getFragment() == null && uri.getRawPath().matches("/[^/].*")
                    && uri.normalize().equals(uri)) return uri;
        }
        throw invalid("Select a registered HTTPS endpoint");
    }

    private static GendoxException invalid(String message) {
        return new GendoxException("INVALID_CONNECTION", message, HttpStatus.BAD_REQUEST);
    }
}
