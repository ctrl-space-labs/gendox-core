package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.spring.batch.model.BatchJobExecution;
import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionRepository;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.flow.FlowExecutionStatus;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * One run of a job per project at a time: a second run that starts while one is going is
 * skipped. A run left behind by a dead server is closed by {@link InterruptedJobsResumer}.
 */
class UniqueInstanceDeciderTest {

    private static final String JOB = "documentSplitterJob";
    private static final String PROJECT = "6f1c2f4e-2d6a-4c55-9a64-0f3e6f2b1d10";
    private static final FlowExecutionStatus CONTINUE = new FlowExecutionStatus("CONTINUE");
    private static final FlowExecutionStatus DUPLICATE = new FlowExecutionStatus("DUPLICATE_EXECUTION");

    private final BatchJobExecutionRepository repository = mock(BatchJobExecutionRepository.class);
    private final UniqueInstanceDecider decider = new UniqueInstanceDecider(repository);

    @Test
    void ofTwoRunsStartedAtTheSameMomentTheFirstGoesAheadAndTheSecondIsADuplicate() {
        // both are STARTED before either decides, so each sees the other
        runningAre(row(10L), row(11L));

        assertThat(decider.decide(execution(10L), null)).isEqualTo(CONTINUE);
        assertThat(decider.decide(execution(11L), null)).isEqualTo(DUPLICATE);
    }

    @Test
    void aRunThatIsStoppingIsStillGoing() {
        // its current chunk may work for minutes after the stop
        runningAre(row(30L), row(31L));

        assertThat(decider.decide(execution(31L), null)).isEqualTo(DUPLICATE);
        verify(repository).findRunningInProject(eq(JOB),
                argThat(statuses -> statuses.contains("STOPPING")), eq(PROJECT), isNull());
    }

    @Test
    void aRunStartedWhileAnotherIsGoingIsSkipped() {
        // the rule itself: today's behavior, kept
        runningAre(row(20L), row(21L));

        assertThat(decider.decide(execution(21L), null)).isEqualTo(DUPLICATE);
    }

    @Test
    void unrelatedTasksInOneProjectCanRunTogether() {
        var task = execution(12L);
        when(task.getJobParameters()).thenReturn(new JobParametersBuilder()
                .addString("projectId", PROJECT).addString("taskId", "another-task").toJobParameters());
        runningAre(row(11L));
        assertThat(decider.decide(task, null)).isEqualTo(CONTINUE);
        verify(repository).findRunningInProject(eq(JOB), anyCollection(), eq(PROJECT), eq("another-task"));
        when(repository.findRunningInProject(eq(JOB), anyCollection(), eq(PROJECT), eq("another-task")))
                .thenReturn(List.of(row(11L)));
        assertThat(decider.decide(task, null)).isEqualTo(DUPLICATE);
    }

    private void runningAre(BatchJobExecution... rows) {
        when(repository.findRunningInProject(anyString(), anyCollection(), anyString(), isNull()))
                .thenReturn(List.of(rows));
        when(repository.findJobExecutionByJobNameAndStatus(anyString(), anyCollection()))
                .thenReturn(List.of(rows));
    }

    private static BatchJobExecution row(Long id) {
        BatchJobExecution row = new BatchJobExecution();
        row.setJobExecutionId(id);
        return row;
    }

    private static JobExecution execution(Long id) {
        JobInstance instance = mock(JobInstance.class);
        when(instance.getJobName()).thenReturn(JOB);
        JobExecution execution = mock(JobExecution.class);
        when(execution.getId()).thenReturn(id);
        when(execution.getJobInstance()).thenReturn(instance);
        when(execution.getJobParameters()).thenReturn(new JobParametersBuilder()
                .addString(JobExecutionParamConstants.PROJECT_ID, PROJECT)
                .toJobParameters());
        return execution;
    }
}
