package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationConnector;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.OrganizationConnectorCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.OrganizationConnectorPredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationConnectorRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TypeService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService.Tool;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.GoogleConnectionService.Provider;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecretCipher;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.ConnectorTypesConstants;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.util.*;

@Service
@RequiredArgsConstructor
public class AgentConnectionService {
    public record Target(UUID userId, UUID organizationId, UUID projectId, String name) {}
    public record Setup(Boolean enabled, String endpoint, String bearer, Set<String> tools, Set<UUID> projectIds) {}
    public record Consent(String state, String code, Set<UUID> projectIds) {}
    public record View(String name, UUID projectId, boolean enabled, String provider, List<String> tools, Set<UUID> projectIds) {}
    record Config(UUID revision, Provider google, String endpoint, String credential, List<Tool> tools, Set<UUID> projectIds) {
        // Only the curated Google read tools are allowed to run unattended.
        boolean requiresApproval() { return google == null; }
    }
    record Connection(String name, UUID projectId, boolean enabled, Config config) {
        View view(boolean organization) {
            return new View(name, projectId, enabled, config.google() == null ? "MCP" : config.google().name(),
                    config.tools().stream().map(Tool::name).toList(), organization ? config.projectIds() : Set.of());
        }
    }

    private final OrganizationConnectorRepository repository;
    private final ProjectService projects;
    private final TypeService types;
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

    // A project entry shadows the default in either query order, even when explicitly disabled.
    Map<String, Connection> effective(UUID org, UUID project) {
        Map<String, Connection> connections = new TreeMap<>();
        var criteria = OrganizationConnectorCriteria.builder()
                .organizationId(org).projectId(project).includeDefaults(true).build();
        for (var row : repository.findAll(OrganizationConnectorPredicates.build(criteria))) {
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
            return save(target, false, new Config(UUID.randomUUID(), null, null, null, List.of(), Set.of()));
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
        if (target.projectId() != null) return Set.of();
        if (ids == null || ids.isEmpty()) throw invalid("Choose the projects that may use this connection");
        projects.validateProjectsBelongToOrganization(ids, target.organizationId());
        return ids;
    }

    private View save(Target target, boolean enabled, Config config) throws GendoxException {
        var row = existing(target).orElseGet(OrganizationConnector::new);
        row.setOrganizationId(target.organizationId());
        row.setProjectId(target.projectId());
        row.setConnectionName(target.name());
        row.setConnectorType(types.getByCategoryAndName(ConnectorTypesConstants.CATEGORY, "AGENT_CONNECTION"));
        row.setActive(enabled);
        row.setConfig(mapper.writeValueAsString(config));
        return read(repository.save(row)).view(target.projectId() == null);
    }

    private Optional<OrganizationConnector> existing(Target target) {
        var criteria = OrganizationConnectorCriteria.builder().organizationId(target.organizationId())
                .projectId(target.projectId()).connectionName(target.name()).build();
        return repository.findOne(OrganizationConnectorPredicates.build(criteria));
    }

    public void delete(Target target) {
        existing(target).ifPresent(repository::delete);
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
