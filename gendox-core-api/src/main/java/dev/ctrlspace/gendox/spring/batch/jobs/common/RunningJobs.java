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

    /** Exit status of a run that its server, and not its user, brought to an end: it is going to be continued. */
    public static final ExitStatus INTERRUPTED = new ExitStatus("INTERRUPTED");

    private static final Logger logger = LoggerFactory.getLogger(RunningJobs.class);

    private static final String SHUTDOWN_EXECUTION = "shutdownExecutionId";
    private final ObjectProvider<Job> jobs;
    private final JobRepository jobRepository;
    private final TransactionTemplate transactions;
    private final BatchJobExecutionRepository batchJobExecutionRepository;

    private final Set<JobExecution> executions = ConcurrentHashMap.newKeySet();
    private volatile boolean serverRunning;

    public RunningJobs(@Qualifier("autoResume") ObjectProvider<Job> jobs,
                       BatchJobExecutionRepository batchJobExecutionRepository,
                       JobRepository jobRepository, TransactionTemplate transactions) {
        this.jobRepository = jobRepository;
        this.transactions = transactions;
        this.jobs = jobs;
        this.batchJobExecutionRepository = batchJobExecutionRepository;
    }

    @Override
    public void beforeJob(JobExecution execution) {
        // Replace the initial JVM-local timestamp immediately, before the first scheduled heartbeat.
        batchJobExecutionRepository.heartbeat(List.of(execution.getId()));
        executions.add(execution);
        if (!serverRunning) {
            interrupt(execution);
        }
    }

    @Override
    public void afterJob(JobExecution execution) {
        if (execution.getStatus() == BatchStatus.STOPPED && stoppedForShutdown(execution)) {
            execution.setExitStatus(INTERRUPTED);
        }
        executions.remove(execution);
    }

    // Spring copies the context on restart. A boolean would also resume a subsequent user stop.
    static boolean stoppedForShutdown(JobExecution execution) {
        return execution.getExecutionContext().getLong(SHUTDOWN_EXECUTION, -1) == execution.getId();
    }

    /** Also passes a stop that was asked through another server on to the run itself. */
    public void heartbeat() {
        // a run that lost the database never reached afterJob
        executions.removeIf(execution -> !execution.isRunning());
        if (executions.isEmpty()) {
            return;
        }

        List<Long> ids = executions.stream().map(JobExecution::getId).toList();
        batchJobExecutionRepository.heartbeat(ids);
        List<Long> stopped = batchJobExecutionRepository.findStoppedOrStoppingIds(ids);
        executions.stream()
                .filter(execution -> execution.isRunning() && stopped.contains(execution.getId()))
                .forEach(execution -> execution.setStatus(BatchStatus.STOPPING));
    }

    @Override
    public void start() {
        serverRunning = true;
    }

    @Override
    public boolean isRunning() {
        return serverRunning;
    }

    /** Spring waits for the callback up to spring.lifecycle.timeout-per-shutdown-phase. */
    @Override
    public void stop(Runnable callback) {
        stop();
        Thread.startVirtualThread(() -> {
            try {
                while (!executions.isEmpty()) {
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
        serverRunning = false;
        for (JobExecution execution : executions) {
            if (execution.isRunning() && !execution.isStopping()) {
                interrupt(execution);
            }
        }
    }

    /** Only opt in jobs that can safely reread a partially completed step. */
    boolean canContinue(JobExecution execution) {
        return jobs.stream()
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
