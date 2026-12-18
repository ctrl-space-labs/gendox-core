package dev.ctrlspace.gendox.gendoxcoreapi.controller;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentAutomation;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AgentRunRepository.Run;
import dev.ctrlspace.gendox.gendoxcoreapi.services.AutomationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
@RequestMapping("organizations/{organizationId}/projects/{projectId}/automations")
@PreAuthorize("@securityUtils.isSignedInPerson() and @securityUtils.hasAuthority('OP_UPDATE_PROJECT', 'getRequestedProjectIdFromPathVariable')")
public class AutomationController {
    private final AutomationService service;
    public record Change(Boolean enabled) {}

    @GetMapping
    public List<AgentAutomation> getAutomations(@PathVariable UUID organizationId, @PathVariable UUID projectId) throws GendoxException {
        return service.getAutomations(service.criteria(organizationId, projectId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public AgentAutomation createAutomation(@PathVariable UUID organizationId, @PathVariable UUID projectId,
                             @RequestBody AutomationService.Definition definition) throws GendoxException {
        return service.createAutomation(service.criteria(organizationId, projectId), definition);
    }

    @PatchMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void updateAutomation(@PathVariable UUID organizationId, @PathVariable UUID projectId, @PathVariable UUID id,
                       @RequestBody Change body) throws GendoxException {
        service.updateAutomation(service.criteria(organizationId, projectId), id, body.enabled(), false);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteAutomation(@PathVariable UUID organizationId, @PathVariable UUID projectId, @PathVariable UUID id) throws GendoxException {
        service.updateAutomation(service.criteria(organizationId, projectId), id, false, true);
    }

    @PostMapping("/{id}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, UUID> triggerAutomation(@PathVariable UUID organizationId, @PathVariable UUID projectId,
                                     @PathVariable UUID id, @RequestHeader("Idempotency-Key") String key) throws GendoxException {
        return Map.of("id", service.triggerAutomation(service.criteria(organizationId, projectId), id, key));
    }

    @GetMapping("/{id}/runs")
    public List<Run> getAutomationRuns(@PathVariable UUID organizationId, @PathVariable UUID projectId,
                             @PathVariable UUID id) throws GendoxException {
        return service.getAutomationRuns(service.criteria(organizationId, projectId), id);
    }
}
