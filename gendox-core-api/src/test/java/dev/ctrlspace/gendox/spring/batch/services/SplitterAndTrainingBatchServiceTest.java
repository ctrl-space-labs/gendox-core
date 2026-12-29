package dev.ctrlspace.gendox.spring.batch.services;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.DocumentInstanceCriteriaJobParamsConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.QueueMessage;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.TimePeriodDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectService;
import dev.ctrlspace.gendox.spring.batch.jobs.common.InterruptedJobsResumer.JobResumed;
import dev.ctrlspace.gendox.spring.batch.utils.JobUtils;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.launch.JobRestartException;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.data.domain.PageImpl;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * The upload poller hands each batch of "document uploaded" messages to this service, then marks
 * the batch handled when it returns. A message marked handled is never looked at again, so the
 * service may return only when the uploaded documents of every project in the batch were processed.
 */
class SplitterAndTrainingBatchServiceTest {

    private final ObjectMapper json = JsonMapper.builder().build();
    private final SplitterBatchService splitter = mock(SplitterBatchService.class);
    private final TrainingBatchService training = mock(TrainingBatchService.class);
    private final ProjectService projectService = mock(ProjectService.class);
    private final UUID first = UUID.randomUUID();
    private final UUID second = UUID.randomUUID();

    private SplitterAndTrainingBatchService service;

    @BeforeEach
    void setUp() throws Exception {
        service = new SplitterAndTrainingBatchService(mock(JobUtils.class), splitter, training, json, projectService,
                "document-upload", new DocumentInstanceCriteriaJobParamsConverter());
        when(projectService.getAllProjects(any(), any())).thenReturn(new PageImpl<>(List.of(project(first), project(second))));
        JobExecution completed = execution(BatchStatus.COMPLETED, ExitStatus.COMPLETED);
        when(splitter.runAutoSplitter(any(), any(), eq(true))).thenReturn(completed);
        when(training.runAutoTraining(any(), any())).thenReturn(completed);
    }

    @Test
    void oneProjectsFailureDoesNotStopTheOtherProjectsInTheBatch() throws Exception {
        when(splitter.runAutoSplitter(eq(first), any(), eq(true))).thenThrow(new JobRestartException("could not start"));

        var result = service.runSplitterAndTrainingForBatchOfFiles(batch(first, second));
        assertThat(result.failedIds()).containsExactly(1L);
        assertThat(result.retryIds()).isEmpty();

        verify(splitter).runAutoSplitter(eq(second), any(), eq(true));
        verify(training).runAutoTraining(eq(second), any());
    }

    @Test
    void aRunSkippedBecauseAnotherWasGoingIsNotReportedAsHandled() throws Exception {
        // the run already going started before this upload, so it does not include it
        JobExecution skipped = execution(BatchStatus.COMPLETED, new ExitStatus("DUPLICATE_EXECUTION"));
        when(splitter.runAutoSplitter(eq(first), any(), eq(true))).thenReturn(skipped);
        List<QueueMessage> batch = batch(first, second);

        assertThat(service.runSplitterAndTrainingForBatchOfFiles(batch).retryIds()).containsExactly(1L);

        verify(training, never()).runAutoTraining(eq(first), any());
        verify(training).runAutoTraining(eq(second), any());
    }

    @Test
    void trainingSkippedBecauseAnotherWasGoingIsNotReportedAsHandled() throws Exception {
        // the training already going does not include what this splitter just made
        JobExecution skipped = execution(BatchStatus.COMPLETED, new ExitStatus("DUPLICATE_EXECUTION"));
        when(training.runAutoTraining(eq(first), any())).thenReturn(skipped);

        assertThat(service.runSplitterAndTrainingForBatchOfFiles(batch(first)).retryIds()).containsExactly(1L);
    }

    @Test
    void aStoppedSplitterIsNotFollowedByTraining() throws Exception {
        JobExecution stopped = execution(BatchStatus.STOPPED, ExitStatus.STOPPED);
        when(splitter.runAutoSplitter(eq(first), any(), eq(true))).thenReturn(stopped);

        var result = service.runSplitterAndTrainingForBatchOfFiles(batch(first));
        assertThat(result.failedIds()).isEmpty();
        assertThat(result.retryIds()).isEmpty();

        verify(training, never()).runAutoTraining(eq(first), any());
    }

    @Test
    void aFailedSplitterDoesNotLaunchTraining() throws Exception {
        JobExecution failed = execution(BatchStatus.FAILED, ExitStatus.FAILED);
        when(splitter.runAutoSplitter(eq(first), any(), eq(true))).thenReturn(failed);
        service.runSplitterAndTraining(first);
        verify(training, never()).runAutoTraining(any(), any());
    }

    @Test
    void aPartialSplitTrainsValidDocumentsAndReportsTheFailure() throws Exception {
        JobExecution failed = execution(BatchStatus.FAILED, ExitStatus.FAILED);
        var step = mock(StepExecution.class);
        when(step.getExitStatus()).thenReturn(new ExitStatus("PARTIAL"));
        when(failed.getStepExecutions()).thenReturn(Set.of(step));
        when(splitter.runAutoSplitter(eq(first), any(), eq(true))).thenReturn(failed);

        var result = service.runSplitterAndTrainingForBatchOfFiles(batch(first));
        verify(training).runAutoTraining(eq(first), any());
        assertThat(result.failedIds()).containsExactly(1L);
    }

    @Test
    void aFailedRunIsNotReportedAsHandled() throws Exception {
        JobExecution failed = execution(BatchStatus.FAILED, ExitStatus.FAILED);
        when(training.runAutoTraining(eq(first), any())).thenReturn(failed);
        var messages = batch(first, second);
        var result = service.runSplitterAndTrainingForBatchOfFiles(messages);
        assertThat(result.failedIds()).containsExactly(1L);
        assertThat(result.retryIds()).isEmpty();
    }

    @Test
    void aResumedStandaloneSplitterDoesNotTrain() throws Exception {
        JobExecution run = execution(BatchStatus.COMPLETED, ExitStatus.COMPLETED);
        when(run.getJobParameters()).thenReturn(new JobParametersBuilder().addString("projectId", first.toString()).toJobParameters());
        service.runTrainingAfter(new JobResumed(run));
        verifyNoInteractions(training);
    }

    @Test
    void aResumedCombinedRunPreservesItsExplicitRange() throws Exception {
        var period = new TimePeriodDTO(Instant.EPOCH, Instant.EPOCH.plusSeconds(60));
        JobExecution run = execution(BatchStatus.COMPLETED, ExitStatus.COMPLETED);
        when(run.getJobParameters()).thenReturn(new JobParametersBuilder()
                .addString("projectId", first.toString()).addString("trainAfterSplit", "true")
                .addString("overrideDefaultPeriod", "true")
                .addString("updatedBetween.from", period.from().toString())
                .addString("updatedBetween.to", period.to().toString()).toJobParameters());
        service.runTrainingAfter(new JobResumed(run));
        verify(training).runAutoTraining(first, period);
    }

    @Test
    void aBatchWhoseRunsCompletedIsHandled() throws Exception {
        // the control for the tests above
        var result = service.runSplitterAndTrainingForBatchOfFiles(batch(first, second));
        assertThat(result.failedIds()).isEmpty();
        assertThat(result.retryIds()).isEmpty();

        verify(training).runAutoTraining(eq(first), any());
        verify(training).runAutoTraining(eq(second), any());
    }

    private List<QueueMessage> batch(UUID... projectIds) {
        return java.util.Arrays.stream(projectIds).map(id -> {
            QueueMessage message = new QueueMessage();
            message.setId(id.equals(first) ? 1L : 2L);
            message.setTopic("document-upload");
            message.setPayload(json.valueToTree(Map.of("projectId", id.toString())));
            return message;
        }).toList();
    }

    private static Project project(UUID id) {
        Project project = new Project();
        project.setId(id);
        project.setAutoTraining(true);
        return project;
    }

    private static JobExecution execution(BatchStatus status, ExitStatus exitStatus) {
        JobExecution execution = mock(JobExecution.class);
        when(execution.getStatus()).thenReturn(status);
        when(execution.getExitStatus()).thenReturn(exitStatus);
        when(execution.isRunning()).thenReturn(false);
        return execution;
    }
}
