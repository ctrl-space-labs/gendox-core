package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxRuntimeException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentAutomation;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.AutomationCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AgentRunRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.AutomationPredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AutomationService {
    public record Definition(String name, String prompt, String cron) {}
    public record Work(UUID runId, AgentAutomation automation) {}

    private final AutomationRepository automations;
    private final AgentRunRepository runs;
    private final ProjectService projects;
    private final SecurityUtils security;

    public AutomationCriteria criteria(UUID organizationId, UUID projectId) throws GendoxException {
        projects.validateProjectsBelongToOrganization(List.of(projectId), organizationId);
        UUID owner = security.getUserId();
        if (owner == null) {
            throw new GendoxException("AUTOMATION_OWNER_REQUIRED", "Sign in to manage automations", HttpStatus.FORBIDDEN);
        }
        return AutomationCriteria.builder().organizationId(organizationId).projectId(projectId).ownerId(owner).build();
    }

    static Instant next(String cron, Instant after) {
        if (cron == null) return null;
        if (cron.length() > 120 || !cron.strip().matches("0\\s+.+")) {
            throw invalid("Use six UTC cron fields with the seconds set to 0");
        }
        try {
            var next = CronExpression.parse(cron).next(after.atOffset(ZoneOffset.UTC));
            if (next == null) throw invalid("No future occurrence");
            return next.toInstant();
        } catch (IllegalArgumentException e) {
            throw invalid("Invalid cron expression");
        }
    }

    private static GendoxRuntimeException invalid(String message) {
        return new GendoxRuntimeException(HttpStatus.BAD_REQUEST, "INVALID_AUTOMATION", message);
    }

    public AgentAutomation createAutomation(AutomationCriteria criteria, Definition definition) {
        if (definition.name() == null || definition.name().isBlank() || definition.name().length() > 120 ||
                definition.prompt() == null || definition.prompt().isBlank() || definition.prompt().length() > 32000) {
            throw invalid("Provide a name up to 120 characters and a prompt up to 32000 characters");
        }
        var automation = new AgentAutomation();
        automation.setOrganizationId(criteria.getOrganizationId());
        automation.setProjectId(criteria.getProjectId());
        automation.setOwnerId(criteria.getOwnerId());
        automation.setName(definition.name());
        automation.setPrompt(definition.prompt());
        automation.setCron(definition.cron());
        automation.setNextRun(next(definition.cron(), Instant.now()));
        return automations.save(automation);
    }

    public List<AgentAutomation> getAutomations(AutomationCriteria criteria) {
        return automations.findAll(AutomationPredicates.build(criteria), Sort.by("name", "id"));
    }

    private AgentAutomation getAutomation(AutomationCriteria criteria, UUID id) {
        var owned = criteria.toBuilder().id(id).build();
        return automations.findOne(AutomationPredicates.build(owned)).orElseThrow(() ->
                new GendoxRuntimeException(HttpStatus.NOT_FOUND, "AUTOMATION_NOT_FOUND", "Automation not found"));
    }

    @Transactional
    public void updateAutomation(AutomationCriteria criteria, UUID id, Boolean enabled, boolean retire) {
        if (enabled == null) throw invalid("Provide enabled");
        var automation = getAutomation(criteria, id);
        automation.setEnabled(enabled);
        automation.setRetired(retire);
        automation.setNextRun(enabled ? next(automation.getCron(), Instant.now()) : null);
        if (!enabled) runs.cancelQueued(id);
    }

    @Transactional
    public UUID triggerAutomation(AutomationCriteria criteria, UUID id, String key) {
        if (key == null || key.isBlank() || key.length() > 128) throw invalid("Invalid Idempotency-Key");
        if (!getAutomation(criteria, id).isEnabled()) throw invalid("Automation paused");
        return runs.enqueue(UUID.randomUUID(), id, "event:" + key);
    }

    @Transactional
    public List<AgentRunRepository.Run> getAutomationRuns(AutomationCriteria criteria, UUID id) {
        return runs.findRecentRuns(getAutomation(criteria, id).getId());
    }

    @Transactional
    public void enqueueDue() {
        runs.pauseInterruptedRuns();
        for (var automation : automations.lockDueAutomations()) {
            runs.enqueue(UUID.randomUUID(), automation.getId(), "time:" + automation.getNextRun());
            automation.setNextRun(next(automation.getCron(), Instant.now()));
        }
    }

    @Transactional
    public Optional<Work> claim() {
        return automations.lockNextAutomation().map(automation -> new Work(runs.claim(automation.getId()), automation));
    }
}
