package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxRuntimeException;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository.*;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.*;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
public class AutomationService {
    public record Definition(String name, String prompt, String cron, String zone) {}
    private final AutomationRepository repository;
    private final ProjectService projects;
    private final SecurityUtils security;

    public Scope scope(UUID organizationId, UUID projectId) throws GendoxException {
        projects.validateProjectsBelongToOrganization(List.of(projectId), organizationId);
        UUID owner = security.getUserId();
        if (owner == null) {
            throw new GendoxException("AUTOMATION_OWNER_REQUIRED", "Sign in to manage automations", HttpStatus.FORBIDDEN);
        }
        return new Scope(organizationId, projectId, owner);
    }

    static OffsetDateTime next(String cron, String zone, Instant after) {
        try {
            ZoneId timeZone = ZoneId.of(zone);
            if (cron == null) return null;
            if (cron.length() > 120 || !cron.strip().matches("0\\s+.+")) {
                throw invalid("Use six cron fields with the seconds set to 0");
            }
            ZonedDateTime time = CronExpression.parse(cron).next(after.atZone(timeZone));
            if (time == null) throw invalid("No future occurrence");
            return time.toOffsetDateTime();
        } catch (IllegalArgumentException | DateTimeException e) {
            throw invalid("Invalid cron or time zone");
        }
    }

    private static GendoxRuntimeException invalid(String message) {
        return new GendoxRuntimeException(HttpStatus.BAD_REQUEST, "INVALID_AUTOMATION", message);
    }

    public Automation create(Scope s, Definition d) {
        if (d.name() == null || d.name().isBlank() || d.name().length() > 120 ||
                d.prompt() == null || d.prompt().isBlank() || d.prompt().length() > 32000) {
            throw invalid("Provide a name up to 120 characters and a prompt up to 32000 characters");
        }
        String zone = d.zone() == null ? "UTC" : d.zone();
        if (zone.length() > 80) throw invalid("Invalid time zone");
        return repository.insert(new Automation(UUID.randomUUID(), s.organizationId(), s.projectId(), s.ownerId(),
                d.name(), d.prompt(), d.cron(), zone, next(d.cron(), zone, Instant.now()), true));
    }

    public List<Automation> list(Scope s) {
        return repository.list(s);
    }

    @Transactional
    public void change(Scope s, UUID id, Boolean enabled, boolean retire) {
        if (enabled == null) throw invalid("Provide enabled");
        Automation a = repository.owned(s, id);
        repository.schedule(id, enabled, retire, enabled ? next(a.cron(), a.zone(), Instant.now()) : null);
    }

    @Transactional
    public UUID trigger(Scope s, UUID id, String key) {
        if (key == null || key.isBlank() || key.length() > 128) throw invalid("Invalid Idempotency-Key");
        if (!repository.owned(s, id).enabled()) throw invalid("Automation paused");
        return repository.enqueue(id, "event:" + key);
    }

    public List<Run> history(Scope s, UUID id) {
        return repository.history(repository.owned(s, id).id());
    }

    @Transactional
    public void enqueueDue() {
        repository.pauseInterruptedRuns();
        for (Automation a : repository.due()) {
            repository.enqueue(a.id(), "time:" + a.nextRun().toInstant());
            repository.schedule(a.id(), true, false, next(a.cron(), a.zone(), Instant.now()));
        }
    }
}
