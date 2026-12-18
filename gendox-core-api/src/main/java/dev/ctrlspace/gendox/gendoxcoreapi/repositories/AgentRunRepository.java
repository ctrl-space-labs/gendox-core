package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentRun;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Repository
public interface AgentRunRepository extends JpaRepository<AgentRun, UUID>, QuerydslPredicateExecutor<AgentRun> {
    interface Run {
        UUID getId();
        String getStatus();
        Instant getCreatedAt();
        UUID getThreadId();
        UUID getQuestionId();
    }

    @Query("""
            select r.id as id, case when r.status = 'WAITING_FOR_TOOLS' then coalesce(t.status, r.status)
                   else r.status end as status, r.createdAt as createdAt, r.threadId as threadId, r.questionId as questionId
            from AgentRun r left join CompletionTurn t on t.id = r.questionId
            where r.automationId = :automationId order by r.createdAt desc limit 50
            """)
    List<Run> findRecentRuns(UUID automationId);

    @Modifying
    @Query("update AgentRun set status = 'CANCELLED' where automationId = :automationId and status = 'QUEUED'")
    void cancelQueued(UUID automationId);

    // PostgreSQL guarantees that duplicate deliveries return the same run ID.
    @Query(value = """
            INSERT INTO gendox_core.agent_run(id, automation_id, event_key, status)
            VALUES (:id, :automationId, :eventKey, 'QUEUED')
            ON CONFLICT (automation_id, event_key) DO UPDATE SET event_key = excluded.event_key RETURNING id
            """, nativeQuery = true)
    UUID enqueue(UUID id, UUID automationId, String eventKey);

    @Query(value = """
            UPDATE gendox_core.agent_run SET status = 'RUNNING', started_at = now()
            WHERE id = (SELECT id FROM gendox_core.agent_run WHERE automation_id = :automationId AND status = 'QUEUED'
                        ORDER BY created_at, id LIMIT 1) RETURNING id
            """, nativeQuery = true)
    UUID claim(UUID automationId);

    // An interrupted tool call may have taken effect. Never replay it automatically.
    @Modifying
    @Query(value = """
            WITH lost AS (
                UPDATE gendox_core.agent_run SET status = 'NEEDS_REVIEW'
                WHERE status = 'RUNNING' AND started_at < now() - interval '1 hour' RETURNING automation_id
            )
            UPDATE gendox_core.agent_automation SET enabled = false, next_run = null
            WHERE id IN (SELECT automation_id FROM lost)
            """, nativeQuery = true)
    void pauseInterruptedRuns();

    @Transactional
    @Modifying
    @Query("update AgentRun set threadId = :thread, questionId = :question where id = :id")
    void started(UUID id, UUID thread, UUID question);

    @Transactional
    @Modifying
    @Query("update AgentRun set status = :status where id = :id and status = 'RUNNING'")
    void finish(UUID id, String status);
}
