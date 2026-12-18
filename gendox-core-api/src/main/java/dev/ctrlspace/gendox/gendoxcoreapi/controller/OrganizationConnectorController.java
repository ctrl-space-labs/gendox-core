package dev.ctrlspace.gendox.gendoxcoreapi.controller;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.OrganizationConnectorConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationConnector;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.OrganizationConnectorDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.AccessCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.services.OrganizationConnectorService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService.Tool;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService.*;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.GoogleConnectionService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import io.micrometer.observation.annotation.Observed;
import io.swagger.v3.oas.annotations.Operation;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/organizations/{organizationId}")
@RequiredArgsConstructor
public class OrganizationConnectorController {

    private final OrganizationConnectorService organizationConnectorService;
    private final OrganizationConnectorConverter organizationConnectorConverter;
    private final SecurityUtils securityUtils;
    private final AgentConnectionService connections;
    private final GoogleConnectionService google;

    private static final String ORGANIZATION = "/connections";
    private static final String PROJECT = "/projects/{projectId}/connections";
    private static final String MANAGE_CONNECTIONS = """
            @securityUtils.isSignedInPerson() and (#projectId == null
            ? @securityUtils.hasAuthority('OP_UPDATE_ORGANIZATION', 'getRequestedOrgIdFromPathVariable')
            : @securityUtils.hasAuthority('OP_UPDATE_PROJECT', 'getRequestedProjectIdFromPathVariable'))
            """;

    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedOrgIdFromPathVariable')")
    @GetMapping("/connectors")
    @Operation(summary = "List all connectors for an organization")
    @Observed(name = "OrganizationConnectorController.getConnectors",
            contextualName = "OrganizationConnectorController#getConnectors")
    public List<OrganizationConnectorDTO> getConnectors(@PathVariable UUID organizationId, Authentication authentication) throws GendoxException {
        boolean includeSecrets = canReadSecrets(organizationId, authentication);
        List<OrganizationConnectorDTO> dtos = new ArrayList<>();
        for (var connector : organizationConnectorService.getAllByOrganizationId(organizationId)) {
            dtos.add(toDTO(connector, includeSecrets));
        }
        return dtos;
    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedOrgIdFromPathVariable')")
    @GetMapping("/connectors/{connectorType}")
    @Operation(summary = "Get a single connector by type")
    @Observed(name = "OrganizationConnectorController.getConnector",
            contextualName = "OrganizationConnectorController#getConnector")
    public OrganizationConnectorDTO getConnector(@PathVariable UUID organizationId,
                                                 @PathVariable String connectorType, Authentication authentication) throws GendoxException {
        var connector = organizationConnectorService.getByOrganizationAndType(organizationId, connectorType);
        return toDTO(connector, canReadSecrets(organizationId, authentication));
    }

    private boolean canReadSecrets(UUID organizationId, Authentication authentication) throws GendoxException {
        return authentication.getPrincipal() instanceof UserProfile user
                && securityUtils.hasAuthority(user, "OP_UPDATE_ORGANIZATION",
                AccessCriteria.builder().orgIds(Set.of(organizationId.toString())).build());
    }

    private OrganizationConnectorDTO toDTO(OrganizationConnector connector, boolean includeSecrets) throws GendoxException {
        var dto = organizationConnectorConverter.toDTO(connector);
        if (!includeSecrets) {
            dto.getConfig().remove("apiKey");
        }
        return dto;
    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_UPDATE_ORGANIZATION', 'getRequestedOrgIdFromPathVariable')")
    @PutMapping(value = "/connectors/{connectorType}", consumes = {"application/json"})
    @Operation(summary = "Upsert a connector for the organization",
            description = "Creates the connector entry if missing, or updates the existing one with the provided config.")
    @Observed(name = "OrganizationConnectorController.upsertConnector",
            contextualName = "OrganizationConnectorController#upsertConnector")
    public OrganizationConnectorDTO upsertConnector(@PathVariable UUID organizationId,
                                                    @PathVariable String connectorType,
                                                    @RequestBody OrganizationConnectorDTO dto) throws GendoxException {
        OrganizationConnector saved = organizationConnectorService.upsert(organizationId, connectorType, dto);
        return organizationConnectorConverter.toDTO(saved);
    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_UPDATE_ORGANIZATION', 'getRequestedOrgIdFromPathVariable')")
    @DeleteMapping("/connectors/{connectorType}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Delete a connector configuration")
    @Observed(name = "OrganizationConnectorController.deleteConnector",
            contextualName = "OrganizationConnectorController#deleteConnector")
    public void deleteConnector(@PathVariable UUID organizationId,
                                @PathVariable String connectorType) throws GendoxException {
        organizationConnectorService.delete(organizationId, connectorType);
    }

    public record Authorization(GoogleConnectionService.Provider provider) {}

    @PreAuthorize("@securityUtils.hasAuthority('OP_ADD_PROJECT_MEMBERS', 'getRequestedProjectIdFromPathVariable')")
    @GetMapping(PROJECT + "/member-access")
    public MemberAccess getMemberAccess(@PathVariable UUID organizationId, @PathVariable UUID projectId)
            throws GendoxException {
        return connections.memberAccess(organizationId, projectId);
    }

    @PreAuthorize(MANAGE_CONNECTIONS)
    @GetMapping({ORGANIZATION, PROJECT})
    public List<View> getConnections(
            @PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId)
            throws GendoxException {
        return connections.list(connections.target(organizationId, projectId, null));
    }

    @PreAuthorize(MANAGE_CONNECTIONS)
    @PostMapping({ORGANIZATION + "/discover", PROJECT + "/discover"})
    public List<Tool> discoverConnectionTools(
            @PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
            @RequestBody Setup setup) throws GendoxException {
        connections.target(organizationId, projectId, null);
        return connections.discover(setup);
    }

    @PreAuthorize(MANAGE_CONNECTIONS)
    @PutMapping({ORGANIZATION + "/{name}", PROJECT + "/{name}"})
    public View upsertConnection(
            @PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
            @PathVariable String name, @RequestBody Setup setup) throws GendoxException {
        return connections.put(connections.target(organizationId, projectId, name), setup);
    }

    @PreAuthorize(MANAGE_CONNECTIONS)
    @PostMapping({ORGANIZATION + "/{name}/authorize", PROJECT + "/{name}/authorize"})
    public Map<String, String> authorizeGoogleConnection(
            @PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
            @PathVariable String name, @RequestBody Authorization request) throws GendoxException {
        return Map.of("url", google.authorize(connections.target(organizationId, projectId, name), request.provider()));
    }

    @PreAuthorize(MANAGE_CONNECTIONS)
    @PostMapping({ORGANIZATION + "/{name}/complete", PROJECT + "/{name}/complete"})
    public View completeGoogleAuthorization(
            @PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
            @PathVariable String name, @RequestBody Consent consent) throws GendoxException {
        return connections.complete(connections.target(organizationId, projectId, name), consent);
    }

    @PreAuthorize("@securityUtils.isSignedInPerson() and @securityUtils.hasAuthority('OP_UPDATE_ORGANIZATION', 'getRequestedOrgIdFromPathVariable')")
    @PutMapping(ORGANIZATION + "/{name}/projects")
    public View updateConnectionProjects(@PathVariable UUID organizationId, @PathVariable String name,
                                         @RequestBody ProjectAccess access) throws GendoxException {
        return connections.updateProjectAccess(connections.target(organizationId, null, name), access);
    }

    @PreAuthorize(MANAGE_CONNECTIONS)
    @PostMapping(PROJECT + "/{name}/use-organization")
    public View useOrganizationConnection(@PathVariable UUID organizationId, @PathVariable UUID projectId,
                                          @PathVariable String name) throws GendoxException {
        return connections.useOrganizationConnection(connections.target(organizationId, projectId, name));
    }

    @PreAuthorize(MANAGE_CONNECTIONS)
    @DeleteMapping({ORGANIZATION + "/{name}", PROJECT + "/{name}"})
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConnection(
            @PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
            @PathVariable String name) throws GendoxException {
        connections.delete(connections.target(organizationId, projectId, name));
    }
}
