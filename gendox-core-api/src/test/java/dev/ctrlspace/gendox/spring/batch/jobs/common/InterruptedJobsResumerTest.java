package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.spring.batch.model.BatchJobExecution;
import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.batch.core.launch.JobOperator;
import org.springframework.batch.core.launch.JobRestartException;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** What happens to the job runs that a shutdown, deploy or crash left behind. */
class InterruptedJobsResumerTest {

    private static final String DIGITIZATION = "documentDigitizationJob";
    private static final Duration ABANDONED_AFTER = Duration.ofMinutes(5);
    private static final Duration RESUME_WITHIN = Duration.ofDays(3);

    private final RunningJobs runningJobs = mock(RunningJobs.class);
    private final UniqueInstanceDecider decider = mock(UniqueInstanceDecider.class);
    private final JobRepository jobRepository = mock(JobRepository.class);
    private final JobOperator jobOperator = mock(JobOperator.class);
    private final BatchJobExecutionRepository repository = mock(BatchJobExecutionRepository.class);
    private final ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
    private final InterruptedJobsResumer resumer = new InterruptedJobsResumer(runningJobs, decider, jobRepository,
            jobOperator, repository, events, new TransactionTemplate(mock(PlatformTransactionManager.class)),
            ABANDONED_AFTER, RESUME_WITHIN);

    @BeforeEach
    void setUp() {
        when(runningJobs.canContinue(any())).thenReturn(true);
        when(jobOperator.recover(any())).thenAnswer(call -> {
            JobExecution execution = call.getArgument(0);
            execution.setStatus(BatchStatus.FAILED);
            return execution;
        });
    }

    @Test
    void aRunWhoseServerDiedIsMarkedToContinue() {
        JobExecution dead = dead(1L, BatchStatus.STARTED);

        resumer.resumeInterruptedJobs();

        assertThat(dead.getStatus()).isEqualTo(BatchStatus.FAILED);
        assertThat(dead.getExitStatus()).isEqualTo(RunningJobs.INTERRUPTED);
        verify(jobRepository).update(dead);
    }

    @Test
    void aRunItsUserWasStoppingWhenTheServerDiedDoesNotContinue() {
        JobExecution dead = dead(2L, BatchStatus.STOPPING);

        resumer.resumeInterruptedJobs();

        assertThat(dead.getStatus()).isEqualTo(BatchStatus.STOPPED);
        assertThat(dead.getExitStatus()).isEqualTo(ExitStatus.STOPPED);
    }

    @Test
    void aRunLeftBehindLongAgoIsOnlyClosed() {
        JobExecution dead = dead(3L, BatchStatus.STARTED);
        dead.setLastUpdated(LocalDateTime.now(ZoneOffset.UTC).minusDays(4));

        resumer.resumeInterruptedJobs();

        assertThat(dead.getExitStatus().getExitCode()).isEqualTo("FAILED");
    }

    @Test
    void aRunThatKillsItsServerEveryTimeIsGivenUp() {
        JobExecution dead = dead(4L, BatchStatus.STARTED);
        List<JobExecution> threeDeaths = List.of(dead, failed(3L), failed(2L));
        when(jobRepository.getJobExecutions(any())).thenReturn(threeDeaths);

        resumer.resumeInterruptedJobs();

        assertThat(dead.getExitStatus().getExitCode()).isEqualTo("FAILED");
    }

    @Test
    void aLongRunThatMakesProgressBetweenDeploysAlwaysContinues() {
        JobExecution dead = dead(4L, BatchStatus.STARTED);
        JobExecution withProgress = failed(3L);
        StepExecution step = new StepExecution(1L, "step", withProgress);
        step.setWriteCount(40);
        withProgress.addStepExecution(step);
        List<JobExecution> deaths = List.of(dead, withProgress, failed(2L));
        when(jobRepository.getJobExecutions(any())).thenReturn(deaths);

        resumer.resumeInterruptedJobs();

        assertThat(dead.getExitStatus()).isEqualTo(RunningJobs.INTERRUPTED);
    }

    @Test
    void anInterruptedRunContinues() throws Exception {
        JobExecution interrupted = interrupted(5L, DIGITIZATION);
        JobExecution resumed = execution(6L, DIGITIZATION);
        when(jobOperator.restart(interrupted)).thenReturn(resumed);

        resumer.resumeInterruptedJobs();

        verify(jobOperator).restart(interrupted);
        verify(events).publishEvent(new InterruptedJobsResumer.JobResumed(resumed));
    }

    @Test
    void pendingRunNeedsToStillBeEligibleForAutoResume() {
        JobExecution job = interrupted(6L, "maintenanceJob");
        when(runningJobs.canContinue(job)).thenReturn(false);
        resumer.resumeInterruptedJobs();
        assertThat(job.getExitStatus().getExitCode()).isEqualTo("FAILED");
        verifyNoInteractions(jobOperator);
    }

    @Test
    void shutdownSurvivesSpringSavingStoppedBeforeTheListenerRuns() throws Exception {
        JobExecution job = interrupted(13L, DIGITIZATION);
        job.setExitStatus(ExitStatus.STOPPED);
        job.getExecutionContext().putLong("shutdownExecutionId", job.getId());
        var next = execution(14L, DIGITIZATION);
        when(jobOperator.restart(job)).thenReturn(next);
        resumer.resumeInterruptedJobs();
        verify(jobOperator).restart(job);
    }

    @Test
    void userStopAfterARestartIgnoresThePreviousExecutionsShutdown() {
        JobExecution job = interrupted(14L, DIGITIZATION);
        job.setExitStatus(ExitStatus.STOPPED);
        job.getExecutionContext().putLong("shutdownExecutionId", 13L);
        resumer.resumeInterruptedJobs();
        verifyNoInteractions(jobOperator);
    }

    @Test
    void aHeartbeatAfterTheScanPreventsRecovery() {
        dead(7L, BatchStatus.STARTED);
        when(repository.lockIfStale(eq(7L), any())).thenReturn(Optional.empty());
        resumer.resumeInterruptedJobs();
        verifyNoInteractions(jobOperator);
    }

    @Test
    void shutdownIsStillResumableIfKilledDuringStopping() {
        JobExecution job = dead(7L, BatchStatus.STOPPING);
        var row = row(7L);
        when(row.isResumeRequested()).thenReturn(true);
        when(repository.lockIfStale(eq(7L), any())).thenReturn(Optional.of(row));
        resumer.resumeInterruptedJobs();
        assertThat(job.getExitStatus()).isEqualTo(RunningJobs.INTERRUPTED);
    }

    @Test
    void aGracefulShutdownAlsoExpires() {
        var old = interrupted(8L, DIGITIZATION);
        old.setLastUpdated(LocalDateTime.now(ZoneOffset.UTC).minusDays(4));
        resumer.resumeInterruptedJobs();
        assertThat(old.getExitStatus().getExitCode()).isEqualTo("FAILED");
        verifyNoInteractions(jobOperator);
    }

    @Test
    void anInterruptedRunWaitsForAnotherOneOfItsProject() throws Exception {
        JobExecution interrupted = interrupted(9L, DIGITIZATION);
        when(decider.findRunningInSameProject(interrupted)).thenReturn(List.of(new BatchJobExecution()));

        resumer.resumeInterruptedJobs();

        verify(jobOperator, never()).restart(any());
        assertThat(interrupted.getExitStatus()).isEqualTo(RunningJobs.INTERRUPTED);
    }

    @Test
    void aRunThatCannotContinueIsNotTriedForeverAndDoesNotHoldBackTheOthers() throws Exception {
        JobExecution broken = interrupted(10L, DIGITIZATION);
        JobExecution fine = interrupted(11L, DIGITIZATION);
        when(jobOperator.restart(fine)).thenReturn(fine);
        var both = List.of(10L, 11L);
        when(repository.findPendingRestarts(any())).thenReturn(both);
        when(jobOperator.restart(broken)).thenThrow(new JobRestartException("no such job"));

        resumer.resumeInterruptedJobs();

        assertThat(broken.getExitStatus().getExitCode()).isEqualTo("FAILED");
        verify(jobOperator).restart(fine);
    }

    private JobExecution dead(long id, BatchStatus status) {
        JobExecution execution = execution(id, DIGITIZATION);
        execution.setStatus(status);
        when(repository.findStale(any(), any())).thenReturn(List.of(id));
        var candidate = row(id);
        when(repository.lockIfStale(eq(id), any())).thenReturn(Optional.of(candidate));
        when(jobRepository.getJobExecutions(any())).thenReturn(List.of(execution));
        return execution;
    }

    private JobExecution interrupted(long id, String jobName) {
        JobExecution execution = execution(id, jobName);
        execution.setStatus(BatchStatus.STOPPED);
        execution.setExitStatus(RunningJobs.INTERRUPTED);
        when(repository.findPendingRestarts(any())).thenReturn(List.of(id));
        return execution;
    }

    private BatchJobExecution row(long id) {
        var row = mock(BatchJobExecution.class);
        when(row.getJobExecutionId()).thenReturn(id);
        return row;
    }

    private JobExecution failed(long id) {
        JobExecution execution = execution(id, DIGITIZATION);
        execution.setStatus(BatchStatus.FAILED);
        return execution;
    }

    private JobExecution execution(long id, String jobName) {
        JobExecution execution = new JobExecution(id, new JobInstance(1L, jobName), new JobParameters());
        execution.setLastUpdated(LocalDateTime.now(ZoneOffset.UTC));
        when(jobRepository.getJobExecution(id)).thenReturn(execution);
        return execution;
    }
}
