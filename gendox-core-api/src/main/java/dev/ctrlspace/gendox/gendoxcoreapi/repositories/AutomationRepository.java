package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import com.querydsl.core.types.Predicate;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentAutomation;
import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface AutomationRepository extends JpaRepository<AgentAutomation, UUID>, QuerydslPredicateExecutor<AgentAutomation> {
    @Override
    List<AgentAutomation> findAll(Predicate predicate, Sort sort);

    @Override
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    Optional<AgentAutomation> findOne(Predicate predicate);

    @Query(value = """
            SELECT * FROM gendox_core.agent_automation WHERE enabled AND NOT retired AND next_run <= now()
            ORDER BY next_run LIMIT 50 FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<AgentAutomation> lockDueAutomations();

    // Lock the automation as well as dispatching the queue entry. Another node can work on a different agent.
    @Query(value = """
            SELECT a.* FROM gendox_core.agent_automation a
            JOIN gendox_core.agent_run r ON r.automation_id = a.id
            WHERE a.enabled AND NOT a.retired AND r.status = 'QUEUED' AND NOT EXISTS (
                SELECT 1 FROM gendox_core.agent_run p WHERE p.automation_id = a.id AND p.status = 'RUNNING')
            ORDER BY r.created_at LIMIT 1 FOR UPDATE OF a SKIP LOCKED
            """, nativeQuery = true)
    Optional<AgentAutomation> lockNextAutomation();

    @Query("select a from AgentAutomation a join AgentRun r on a.id = r.automationId where r.questionId = :questionId")
    Optional<AgentAutomation> findByQuestionId(UUID questionId);
}
