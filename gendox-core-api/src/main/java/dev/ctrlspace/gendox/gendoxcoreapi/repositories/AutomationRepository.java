package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxRuntimeException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
@RequiredArgsConstructor
public class AutomationRepository {
    public record Scope(UUID organizationId, UUID projectId, UUID ownerId) {}
    public record Automation(UUID id, UUID organizationId, UUID projectId, UUID ownerId, String name,
                             String prompt, String cron, String zone, OffsetDateTime nextRun, boolean enabled) {}
    public record Run(UUID id, String status, OffsetDateTime createdAt, UUID threadId, UUID questionId) {}
    public record Work(UUID runId, Automation automation) {}

    private final JdbcClient db;
    private static final String OWNED = """
            SELECT * FROM gendox_core.agent_automation
            WHERE organization_id=? AND project_id=? AND owner_id=? AND NOT retired
            """;

    public List<Automation> list(Scope s) {
        return db.sql(OWNED + " ORDER BY name,id").params(s.organizationId(), s.projectId(), s.ownerId())
                .query(Automation.class).list();
    }

    public Automation owned(Scope s, UUID id) {
        return db.sql(OWNED + " AND id=? FOR UPDATE").params(s.organizationId(), s.projectId(), s.ownerId(), id)
                .query(Automation.class).optional().orElseThrow(() ->
                        new GendoxRuntimeException(HttpStatus.NOT_FOUND, "AUTOMATION_NOT_FOUND", "Automation not found"));
    }

    public Automation insert(Automation a) {
        return db.sql("""
                INSERT INTO gendox_core.agent_automation(id,organization_id,project_id,owner_id,name,prompt,cron,zone,next_run)
                VALUES (?,?,?,?,?,?,?,?,?) RETURNING *
                """).params(a.id(), a.organizationId(), a.projectId(), a.ownerId(), a.name(), a.prompt(),
                a.cron(), a.zone(), a.nextRun()).query(Automation.class).single();
    }

    public void schedule(UUID id, boolean enabled, boolean retire, OffsetDateTime next) {
        db.sql("UPDATE gendox_core.agent_automation SET enabled=?, retired=?, next_run=? WHERE id=?")
                .params(enabled, retire, next, id).update();
        if (!enabled) {
            db.sql("UPDATE gendox_core.agent_run SET status='CANCELLED' WHERE automation_id=? AND status='QUEUED'")
                    .param(id).update();
        }
    }

    public void pauseInterruptedRuns() {
        // Never replay an interrupted call. The owner can inspect the thread and re-enable the schedule.
        db.sql("""
                WITH lost AS (
                    UPDATE gendox_core.agent_run SET status='NEEDS_REVIEW'
                    WHERE status='RUNNING' AND started_at < now() - interval '1 hour' RETURNING automation_id
                )
                UPDATE gendox_core.agent_automation SET enabled=false,next_run=null WHERE id IN (SELECT automation_id FROM lost)
                """).update();
    }

    public List<Automation> due() {
        return db.sql("""
                SELECT * FROM gendox_core.agent_automation WHERE enabled AND next_run <= now()
                ORDER BY next_run LIMIT 50 FOR UPDATE SKIP LOCKED
                """).query(Automation.class).list();
    }

    public UUID enqueue(UUID id, String key) {
        return db.sql("""
                INSERT INTO gendox_core.agent_run(id,automation_id,event_key,status) VALUES (?,?,?,'QUEUED')
                ON CONFLICT (automation_id,event_key) DO UPDATE SET event_key=excluded.event_key RETURNING id
                """).params(UUID.randomUUID(), id, key).query(UUID.class).single();
    }

    public List<Run> history(UUID id) {
        return db.sql("""
                SELECT r.id, CASE WHEN r.status='WAITING_FOR_TOOLS' THEN coalesce(t.status,r.status)
                       ELSE r.status END AS status, r.created_at,r.thread_id,r.question_id
                FROM gendox_core.agent_run r LEFT JOIN gendox_core.completion_turn t ON t.id=r.question_id
                WHERE r.automation_id=? ORDER BY r.created_at DESC LIMIT 50
                """).param(id).query(Run.class).list();
    }

    @Transactional
    public Optional<Work> claim() {
        // Lock the automation as well as the queue entry. Another node can work on a different agent.
        return db.sql("""
                SELECT a.* FROM gendox_core.agent_automation a
                JOIN gendox_core.agent_run r ON r.automation_id=a.id
                WHERE a.enabled AND r.status='QUEUED' AND NOT EXISTS (
                    SELECT 1 FROM gendox_core.agent_run p WHERE p.automation_id=a.id AND p.status='RUNNING')
                ORDER BY r.created_at LIMIT 1 FOR UPDATE OF a SKIP LOCKED
                """).query(Automation.class).optional().map(a -> {
            UUID id = db.sql("""
                    UPDATE gendox_core.agent_run SET status='RUNNING', started_at=now()
                    WHERE id=(SELECT id FROM gendox_core.agent_run WHERE automation_id=? AND status='QUEUED'
                              ORDER BY created_at,id LIMIT 1) RETURNING id
                    """).param(a.id()).query(UUID.class).single();
            return new Work(id, a);
        });
    }

    public void started(UUID id, UUID thread, UUID question) {
        db.sql("UPDATE gendox_core.agent_run SET thread_id=?, question_id=? WHERE id=?")
                .params(thread, question, id).update();
    }

    public void finish(UUID id, String status) {
        db.sql("UPDATE gendox_core.agent_run SET status=? WHERE id=? AND status='RUNNING'")
                .params(status, id).update();
    }
}
