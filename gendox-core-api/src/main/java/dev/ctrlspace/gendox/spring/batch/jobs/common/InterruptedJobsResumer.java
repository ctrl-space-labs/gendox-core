package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.spring.batch.model.BatchJobExecution;
import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionRepository;
import dev.ctrlspace.gendox.spring.batch.utils.JobUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

/**
 * Continues the job runs that a shutdown, deploy or crash interrupted (see {@link RunningJobs}).
 * <p>
 * To continue is a Spring Batch restart: a new execution of the same job instance, with the same parameters. Steps that
 * completed are skipped; the interrupted step reads its items from the beginning and its processor skips the ones that
 * are already done. Only jobs qualified with {@code autoResume} are restarted.
 */
@Component
public class InterruptedJobsResumer {

    public record JobResumed(JobExecution execution) {}

    private static final Logger logger = LoggerFactory.getLogger(InterruptedJobsResumer.class);

    private static final int MAX_DEATHS_WITHOUT_PROGRESS = 3;

    private final RunningJobs runningJobs;
    private final UniqueInstanceDecider uniqueInstanceDecider;
    private final JobRepository jobRepository;
    private final JobOperator jobOperator;
    private final BatchJobExecutionRepository batchJobExecutionRepository;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;
    private final Duration abandonedAfter;
    private final Duration resumeWithin;

    public InterruptedJobsResumer(RunningJobs runningJobs,
                                  UniqueInstanceDecider uniqueInstanceDecider,
                                  JobRepository jobRepository,
                                  JobOperator jobOperator,
                                  BatchJobExecutionRepository batchJobExecutionRepository,
                                  ApplicationEventPublisher events,
                                  TransactionTemplate transactions,
                                  @Value("${gendox.batch-jobs.abandoned-after}") Duration abandonedAfter,
                                  @Value("${gendox.batch-jobs.resume-within}") Duration resumeWithin) {
        this.runningJobs = runningJobs;
        this.uniqueInstanceDecider = uniqueInstanceDecider;
        this.jobRepository = jobRepository;
        this.jobOperator = jobOperator;
        this.batchJobExecutionRepository = batchJobExecutionRepository;
        this.events = events;
        this.transactions = transactions;
        this.abandonedAfter = abandonedAfter;
        this.resumeWithin = resumeWithin;
    }

    public void resumeInterruptedJobs() {
        // this server's own runs come first: after a pause (sleep, lost database) they would look dead
        runningJobs.heartbeat();

        LocalDateTime now = LocalDateTime.now(ZoneOffset.UTC);
        LocalDateTime staleBefore = now.minus(abandonedAfter);
        LocalDateTime resumeSince = now.minus(resumeWithin);
        for (Long id : batchJobExecutionRepository.findStale(JobUtils.RUNNING_STATUSES, staleBefore)) {
            try {
                transactions.executeWithoutResult(tx -> batchJobExecutionRepository.lockIfStale(id, staleBefore)
                        .ifPresent(row -> closeDeadRun(row, resumeSince)));
            } catch (Exception e) {
                logger.error("Could not close stale job execution {}", id, e);
            }
        }
        // Restart outside the recovery transaction. Spring Batch creates a new execution.
        for (Long id : batchJobExecutionRepository.findPendingRestarts(resumeSince)) {
            try {
                JobExecution execution = jobRepository.getJobExecution(id);
                if (RunningJobs.INTERRUPTED.equals(execution.getExitStatus()) || RunningJobs.stoppedForShutdown(execution)) {
                    resume(execution, resumeSince);
                }
            } catch (Exception e) {
                logger.error("Could not check interrupted job execution {}", id, e);
            }
        }
    }

    private void closeDeadRun(BatchJobExecution row, LocalDateTime resumeSince) {
        JobExecution execution = jobRepository.getJobExecution(row.getJobExecutionId());
        boolean userStop = execution.isStopping() && !row.isResumeRequested();
        LocalDateTime lastSeen = execution.getLastUpdated() == null ? execution.getCreateTime() : execution.getLastUpdated();
        jobOperator.recover(execution); // closes the open steps as well

        boolean resume = !userStop && !lastSeen.isBefore(resumeSince)
                && runningJobs.canContinue(execution) && !keepsDyingWithoutProgress(execution);
        if (userStop) {
            execution.setStatus(BatchStatus.STOPPED);
            execution.setExitStatus(ExitStatus.STOPPED);
        } else {
            execution.setExitStatus(resume ? RunningJobs.INTERRUPTED : ExitStatus.FAILED);
        }
        jobRepository.update(execution);
        logger.warn("Closed job execution {} after losing its heartbeat, resume={}", execution.getId(), resume);
    }

    /** The job itself may be what kills the server, e.g. a file that takes all the memory. */
    private boolean keepsDyingWithoutProgress(JobExecution execution) {
        return jobRepository.getJobExecutions(execution.getJobInstance()).stream()
                .limit(MAX_DEATHS_WITHOUT_PROGRESS)
                .filter(run -> run.getStatus() == BatchStatus.FAILED)
                .filter(run -> run.getStepExecutions().stream().mapToLong(StepExecution::getWriteCount).sum() == 0)
                .count() == MAX_DEATHS_WITHOUT_PROGRESS;
    }

    private void resume(JobExecution execution, LocalDateTime resumeSince) {
        if (execution.getLastUpdated().isBefore(resumeSince) || !runningJobs.canContinue(execution)) {
            execution.setExitStatus(ExitStatus.FAILED.addExitDescription("Automatic restart no longer eligible"));
            jobRepository.update(execution);
            return;
        }
        if (!uniqueInstanceDecider.findRunningInSameProject(execution).isEmpty()) {
            return; // it would be skipped as a duplicate; the next check tries again
        }
        JobExecution resumed;
        try {
            resumed = jobOperator.restart(execution);
            logger.info("Job execution {} ({}) continues as execution {}", execution.getId(),
                    execution.getJobInstance().getJobName(), resumed.getId());
        } catch (Exception e) {
            logger.error("Job execution {} cannot be continued", execution.getId(), e);
            execution.setExitStatus(ExitStatus.FAILED.addExitDescription(e));
            jobRepository.update(execution);
            return;
        }
        events.publishEvent(new JobResumed(resumed));
    }
}
