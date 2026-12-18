package dev.ctrlspace.gendox.gendoxcoreapi.controller;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.McpClientService.Tool;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService.*;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.GoogleConnectionService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping({"organizations/{organizationId}/connections",
        "organizations/{organizationId}/projects/{projectId}/connections"})
@PreAuthorize("""
        @securityUtils.isSignedInPerson() and (#projectId == null
        ? @securityUtils.hasAuthority('OP_UPDATE_ORGANIZATION', 'getRequestedOrgIdFromPathVariable')
        : @securityUtils.hasAuthority('OP_UPDATE_PROJECT', 'getRequestedProjectIdFromPathVariable'))
        """)
public class AgentConnectionController {
    private final AgentConnectionService connections;
    private final GoogleConnectionService google;

    public record Authorization(GoogleConnectionService.Provider provider) {}

    @GetMapping
    public List<View> getConnections(@PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId)
            throws GendoxException {
        return connections.list(connections.target(organizationId, projectId, null));
    }

    @PostMapping("/discover")
    public List<Tool> discoverConnectionTools(@PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
                               @RequestBody Setup setup) throws GendoxException {
        connections.target(organizationId, projectId, null);
        return connections.discover(setup);
    }

    @PutMapping("/{name}")
    public View upsertConnection(@PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
                    @PathVariable String name, @RequestBody Setup setup) throws GendoxException {
        return connections.put(connections.target(organizationId, projectId, name), setup);
    }

    @PostMapping("/{name}/authorize")
    public Map<String, String> authorizeGoogleConnection(@PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
                                         @PathVariable String name, @RequestBody Authorization request) throws GendoxException {
        return Map.of("url", google.authorize(connections.target(organizationId, projectId, name), request.provider()));
    }

    @PostMapping("/{name}/complete")
    public View completeGoogleAuthorization(@PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
                         @PathVariable String name, @RequestBody Consent consent) throws GendoxException {
        return connections.complete(connections.target(organizationId, projectId, name), consent);
    }

    @DeleteMapping("/{name}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteConnection(@PathVariable UUID organizationId, @PathVariable(required = false) UUID projectId,
                       @PathVariable String name) throws GendoxException {
        connections.delete(connections.target(organizationId, projectId, name));
    }
}
