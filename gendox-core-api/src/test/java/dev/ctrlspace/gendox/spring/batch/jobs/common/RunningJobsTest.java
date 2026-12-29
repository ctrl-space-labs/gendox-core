package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.Job;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** What a shutdown does to the job runs of the server. */
class RunningJobsTest {

    private static final String JOB = "documentDigitizationJob";
    private static final String NOT_RESTARTABLE = "deepThinkingJob";

    private final BatchJobExecutionRepository repository = mock(BatchJobExecutionRepository.class);
    private final JobRepository jobs = mock(JobRepository.class);
    private final RunningJobs runningJobs = new RunningJobs(
            new StaticListableBeanFactory(Map.of(JOB, job(JOB, true), NOT_RESTARTABLE, job(NOT_RESTARTABLE, false)))
                    .getBeanProvider(Job.class),
            repository, jobs, new TransactionTemplate(mock(PlatformTransactionManager.class)));

    @BeforeEach
    void setUp() {
        when(repository.requestStop(anyLong(), eq(true))).thenReturn(1);
        runningJobs.start();
    }

    @Test
    void shutdownInterruptsARunAndWaitsUntilItsEndIsSaved() throws Exception {
        JobExecution execution = started(1L, JOB);
        CountDownLatch stopped = new CountDownLatch(1);

        runningJobs.stop(stopped::countDown);

        assertThat(execution.isStopping()).isTrue();
        // Shutdown intent must already be durable if the process dies before afterJob.
        verify(repository).requestStop(1L, true);
        verify(jobs).updateExecutionContext(execution);
        assertThat(stopped.await(300, TimeUnit.MILLISECONDS)).isFalse();

        execution.setStatus(BatchStatus.STOPPED);
        runningJobs.afterJob(execution);

        assertThat(execution.getExitStatus()).isEqualTo(RunningJobs.INTERRUPTED);
        assertThat(stopped.await(5, TimeUnit.SECONDS)).isTrue();
        verify(repository, times(1)).requestStop(1L, true);
    }

    @Test
    void aRunItsUserStoppedJustBeforeTheShutdownIsNotInterrupted() {
        JobExecution execution = started(2L, JOB);
        when(repository.requestStop(2L, true)).thenReturn(0);

        runningJobs.stop();
        execution.setStatus(BatchStatus.STOPPED);
        execution.setExitStatus(ExitStatus.STOPPED);
        runningJobs.afterJob(execution);

        assertThat(execution.getExitStatus()).isEqualTo(ExitStatus.STOPPED);
    }

    @Test
    void aRunThatCompletesDuringTheShutdownStaysCompleted() {
        JobExecution execution = started(3L, JOB);

        runningJobs.stop();
        execution.setStatus(BatchStatus.COMPLETED);
        execution.setExitStatus(ExitStatus.COMPLETED);
        runningJobs.afterJob(execution);

        assertThat(execution.getExitStatus()).isEqualTo(ExitStatus.COMPLETED);
    }

    @Test
    void aRunLaunchedDuringTheShutdownIsInterruptedAtOnce() {
        runningJobs.stop();

        assertThat(started(4L, JOB).isStopping()).isTrue();
    }

    @Test
    void aJobThatCannotContinueIsLeftToFinish() {
        JobExecution execution = started(5L, NOT_RESTARTABLE);

        runningJobs.stop();

        assertThat(execution.isStopping()).isFalse();
    }

    @Test
    void theHeartbeatPassesAStopFromAnotherServerOnToTheRun() {
        JobExecution stopped = started(6L, JOB);
        when(repository.findStoppedOrStoppingIds(List.of(6L))).thenReturn(List.of(6L));

        runningJobs.heartbeat();

        verify(repository, times(2)).heartbeat(List.of(6L));
        assertThat(stopped.isStopping()).isTrue();
    }

    @Test
    void onlyLocalExecutionsReceiveHeartbeats() {
        JobExecution local = started(9L, JOB);
        runningJobs.heartbeat();
        verify(repository, times(2)).heartbeat(List.of(9L));
        runningJobs.afterJob(local);
        runningJobs.heartbeat();
        verify(repository, times(2)).heartbeat(any());
    }

    @Test
    void aRunThatEndedWithoutTellingHasNoHeartbeat() {
        // the database was gone when it wanted to save its end
        started(7L, JOB).setStatus(BatchStatus.FAILED);

        runningJobs.heartbeat();

        verify(repository, times(1)).heartbeat(any());
    }

    private static Job job(String name, boolean restartable) {
        Job job = mock(Job.class);
        when(job.getName()).thenReturn(name);
        when(job.isRestartable()).thenReturn(restartable);
        return job;
    }

    private JobExecution started(long id, String jobName) {
        JobExecution execution = new JobExecution(id, new JobInstance(id, jobName), new JobParameters());
        execution.setStatus(BatchStatus.STARTED);
        runningJobs.beforeJob(execution);
        return execution;
    }
}
