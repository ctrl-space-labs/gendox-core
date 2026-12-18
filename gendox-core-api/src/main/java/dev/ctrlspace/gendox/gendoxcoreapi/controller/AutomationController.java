package dev.ctrlspace.gendox.gendoxcoreapi.controller;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository.Automation;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository.Run;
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
    public List<Automation> list(@PathVariable UUID organizationId, @PathVariable UUID projectId) throws GendoxException {
        return service.list(service.scope(organizationId, projectId));
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public Automation create(@PathVariable UUID organizationId, @PathVariable UUID projectId,
                             @RequestBody AutomationService.Definition definition) throws GendoxException {
        return service.create(service.scope(organizationId, projectId), definition);
    }

    @PatchMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void change(@PathVariable UUID organizationId, @PathVariable UUID projectId, @PathVariable UUID id,
                       @RequestBody Change body) throws GendoxException {
        service.change(service.scope(organizationId, projectId), id, body.enabled(), false);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void retire(@PathVariable UUID organizationId, @PathVariable UUID projectId, @PathVariable UUID id) throws GendoxException {
        service.change(service.scope(organizationId, projectId), id, false, true);
    }

    @PostMapping("/{id}/runs")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, UUID> trigger(@PathVariable UUID organizationId, @PathVariable UUID projectId,
                                     @PathVariable UUID id, @RequestHeader("Idempotency-Key") String key) throws GendoxException {
        return Map.of("id", service.trigger(service.scope(organizationId, projectId), id, key));
    }

    @GetMapping("/{id}/runs")
    public List<Run> history(@PathVariable UUID organizationId, @PathVariable UUID projectId,
                             @PathVariable UUID id) throws GendoxException {
        return service.history(service.scope(organizationId, projectId), id);
    }
}
