package dev.ctrlspace.gendox.spring.batch.repositories;

import dev.ctrlspace.gendox.spring.batch.model.BatchJobExecution;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

@Repository
public interface BatchJobExecutionRepository extends JpaRepository<BatchJobExecution, Long>, QuerydslPredicateExecutor<BatchJobExecution>, BatchJobExecutionRepositoryCustom
{

    @EntityGraph(attributePaths = "batchJobExecutionParams")
    List<BatchJobExecution> findByJobExecutionIdIn(Collection<Long> ids);

    @Query("select job " +
            "from BatchJobExecution job " +
            "   join BatchJobInstance instance on job.jobInstanceId = instance.jobInstanceId " +
            "where job.status in :statuses " +
            "   and instance.jobName = :jobName ")
    List<BatchJobExecution> findJobExecutionByJobNameAndStatus(@Param("jobName") String jobName,
                                                               @Param("statuses") Collection<String> statuses);

    @Query("""
            select job from BatchJobExecution job
            join BatchJobInstance instance on job.jobInstanceId = instance.jobInstanceId
            join job.batchJobExecutionParams project
            where job.status in :statuses and instance.jobName = :jobName
              and project.parameterName = 'projectId' and project.parameterValue = :projectId
              and (:taskId is null or exists (
                  select 1 from BatchJobExecutionParams task where task.jobExecutionId = job.jobExecutionId
                    and task.parameterName = 'taskId' and task.parameterValue = :taskId))
            """)
    List<BatchJobExecution> findRunningInProject(String jobName, Collection<String> statuses, String projectId, String taskId);

    /** The server running these executions is alive. Leaves the version alone, so Spring Batch's own updates go through. */
    @Modifying
    @Transactional
    @Query(value = """
            update gendox_jobs.batch_job_execution
            set last_updated = current_timestamp at time zone 'UTC'
            where job_execution_id in (:ids)
              and status in ('STARTING', 'STARTED', 'STOPPING')
            """, nativeQuery = true)
    void heartbeat(@Param("ids") Collection<Long> ids);

    @Query("select job.jobExecutionId from BatchJobExecution job " +
            "where job.jobExecutionId in :ids and job.status not in ('STARTING', 'STARTED')")
    List<Long> findStoppedOrStoppingIds(Collection<Long> ids);

    /** The first stop request owns the reason. Never turn a user stop into a shutdown. */
    @Modifying
    @Transactional
    @Query(value = """
            update gendox_jobs.batch_job_execution
            set status = 'STOPPING', version = version + 1,
                exit_code = case when :resume then 'INTERRUPTED' else 'STOPPED' end
            where job_execution_id = :id
              and status in ('STARTING', 'STARTED')
            """, nativeQuery = true)
    int requestStop(long id, boolean resume);

    // Spring Batch stores timestamps without an offset. Both sides of the heartbeat comparison use UTC.
    @Query(value = """
            select job_execution_id from gendox_jobs.batch_job_execution
            where status in (:statuses) and coalesce(last_updated, create_time) < :before
            """, nativeQuery = true)
    List<Long> findStale(Collection<String> statuses, LocalDateTime before);

    @Query(value = """
            select * from gendox_jobs.batch_job_execution
            where job_execution_id = :id and status in ('STARTING','STARTED','STOPPING')
              and coalesce(last_updated, create_time) < :before for update skip locked
            """, nativeQuery = true)
    Optional<BatchJobExecution> lockIfStale(long id, LocalDateTime before);

    // Spring saves STOPPED before afterJob. The context distinguishes a shutdown in that window from a user stop.
    @Query(value = """
            select job.job_execution_id from gendox_jobs.batch_job_execution job
            where ((job.exit_code = 'INTERRUPTED' and job.status in ('STOPPED','FAILED'))
                or (job.status = 'STOPPED' and job.exit_code = 'STOPPED' and job.last_updated >= :since))
              and not exists (select 1 from gendox_jobs.batch_job_execution newer
                              where newer.job_instance_id = job.job_instance_id
                                and newer.job_execution_id > job.job_execution_id)
            order by job.job_execution_id
            """, nativeQuery = true)
    List<Long> findPendingRestarts(LocalDateTime since);
}
