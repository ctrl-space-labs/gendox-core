package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.listener.JobExecutionListener;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Tracks local executions and saves shutdown intent before Spring Batch stops at a chunk boundary. */
@Component
public class RunningJobs implements JobExecutionListener, SmartLifecycle {

    /** Recovery can restart an interrupted execution. An explicit user stop stays stopped. */
    public static final ExitStatus INTERRUPTED = new ExitStatus("INTERRUPTED");

    private static final Logger logger = LoggerFactory.getLogger(RunningJobs.class);

    private static final String SHUTDOWN_EXECUTION = "shutdownExecutionId";
    private final ObjectProvider<Job> resumableJobs;
    private final JobRepository jobRepository;
    private final TransactionTemplate transactions;
    private final BatchJobExecutionRepository batchJobExecutionRepository;

    private final Set<JobExecution> localExecutions = ConcurrentHashMap.newKeySet();
    // SmartLifecycle.stop() can race with beforeJob() on a worker thread.
    private volatile boolean lifecycleRunning;

    public RunningJobs(@Qualifier("autoResume") ObjectProvider<Job> resumableJobs,
                       BatchJobExecutionRepository batchJobExecutionRepository,
                       JobRepository jobRepository, TransactionTemplate transactions) {
        this.jobRepository = jobRepository;
        this.transactions = transactions;
        this.resumableJobs = resumableJobs;
        this.batchJobExecutionRepository = batchJobExecutionRepository;
    }

    @Override
    public void beforeJob(JobExecution execution) {
        // Replace the initial JVM-local timestamp immediately, before the first scheduled heartbeat.
        batchJobExecutionRepository.heartbeat(List.of(execution.getId()));
        localExecutions.add(execution);
        if (!lifecycleRunning) {
            interrupt(execution);
        }
    }

    @Override
    public void afterJob(JobExecution execution) {
        if (execution.getStatus() == BatchStatus.STOPPED && stoppedForShutdown(execution)) {
            execution.setExitStatus(INTERRUPTED);
        }
        localExecutions.remove(execution);
    }

    // Spring copies the context on restart. A boolean would also resume a subsequent user stop.
    static boolean stoppedForShutdown(JobExecution execution) {
        return execution.getExecutionContext().getLong(SHUTDOWN_EXECUTION, -1) == execution.getId();
    }

    /** Refresh this JVM’s executions and apply stop requests submitted to any instance. */
    public void heartbeat() {
        // An execution can fail before Spring calls afterJob.
        localExecutions.removeIf(execution -> !execution.isRunning());
        if (localExecutions.isEmpty()) {
            return;
        }

        List<Long> ids = localExecutions.stream().map(JobExecution::getId).toList();
        batchJobExecutionRepository.heartbeat(ids);
        List<Long> stopped = batchJobExecutionRepository.findStoppedOrStoppingIds(ids);
        localExecutions.stream()
                .filter(execution -> execution.isRunning() && stopped.contains(execution.getId()))
                .forEach(execution -> execution.setStatus(BatchStatus.STOPPING));
    }

    @Override
    public void start() {
        lifecycleRunning = true;
    }

    @Override
    public boolean isRunning() {
        return lifecycleRunning;
    }

    /** Spring waits for the callback up to spring.lifecycle.timeout-per-shutdown-phase. */
    @Override
    public void stop(Runnable callback) {
        stop();
        Thread.startVirtualThread(() -> {
            try {
                while (!localExecutions.isEmpty()) {
                    Thread.sleep(100);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } finally {
                callback.run();
            }
        });
    }

    @Override
    public void stop() {
        lifecycleRunning = false;
        for (JobExecution execution : localExecutions) {
            if (execution.isRunning() && !execution.isStopping()) {
                interrupt(execution);
            }
        }
    }

    boolean canContinue(JobExecution execution) {
        return resumableJobs.stream()
                .filter(job -> job.getName().equals(execution.getJobInstance().getJobName()))
                .anyMatch(Job::isRestartable);
    }

    /** Spring Batch checks the status after every chunk and before every step. */
    private void interrupt(JobExecution execution) {
        if (!canContinue(execution)) {
            return;
        }
        logger.info("The server is shutting down: interrupting job execution {} ({})",
                execution.getId(), execution.getJobInstance().getJobName());
        try {
            transactions.executeWithoutResult(tx -> {
                if (batchJobExecutionRepository.requestStop(execution.getId(), true) == 1) {
                    execution.getExecutionContext().putLong(SHUTDOWN_EXECUTION, execution.getId());
                    jobRepository.updateExecutionContext(execution);
                    execution.setStatus(BatchStatus.STOPPING);
                }
            });
        } catch (Exception e) {
            logger.warn("Could not request shutdown of execution {}. Recovery will check its heartbeat.", execution.getId(), e);
        }
    }
}
