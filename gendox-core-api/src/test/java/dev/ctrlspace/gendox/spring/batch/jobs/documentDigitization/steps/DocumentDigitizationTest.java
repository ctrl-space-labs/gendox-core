package dev.ctrlspace.gendox.spring.batch.jobs.documentDigitization.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskDocumentMetadataDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskNodeValueDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.*;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.io.IOException;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.util.ReflectionTestUtils.setField;

class DocumentDigitizationTest {
    private final TaskNodeService nodes = mock(TaskNodeService.class);
    private final DownloadService downloads = mock(DownloadService.class);
    private final DocumentDigitizationService digitization = mock(DocumentDigitizationService.class);
    private final TaskNode node = new TaskNode();
    private final DocumentInstance document = new DocumentInstance();
    private final JobExecution job = new JobExecution(1L, new JobInstance(1L, "digitization"),
            new JobParametersBuilder().addString("taskId", UUID.randomUUID().toString()).toJobParameters());

    private TaskDocumentMetadataDTO input(TaskNode... existing) {
        node.setId(UUID.randomUUID());
        node.setTaskId(UUID.randomUUID());
        node.setDocumentId(UUID.randomUUID());
        document.setNumberOfPages(2);
        document.setRemoteUrl("test.pdf");
        return TaskDocumentMetadataDTO.builder().existingAnswers(List.of(existing)).taskNode(node).documentInstance(document).taskNodeId(node.getId()).build();
    }

    @Test
    void aPageOfMissingDocumentsDoesNotHideTheFollowingPages() throws Exception {
        var reader = new DocumentDigitizationReader(nodes);
        reader.setPageSize(1);
        setField(reader, "docPageChunkSize", 20);
        reader.beforeStep(new StepExecution(1L, "step", job));
        var valid = input();
        when(nodes.getTaskDocumentMetadataByCriteria(any(), any())).thenAnswer(call -> {
            Pageable page = call.getArgument(1);
            var row = page.getPageNumber() == 2 ? valid : TaskDocumentMetadataDTO.builder().build();
            return new PageImpl<>(List.of(row), page, 3);
        });
        assertThat(reader.read().getTaskNodeId()).isEqualTo(node.getId());
        assertThat(reader.read()).isNull();
    }

    @Test
    void oneLookupCoversMultipleRangesOfTheSameDocument() throws Exception {
        var reader = new DocumentDigitizationReader(nodes);
        reader.setPageSize(10);
        setField(reader, "docPageChunkSize", 20);
        reader.beforeStep(new StepExecution(1L, "step", job));
        var input = input();
        document.setNumberOfPages(46);
        input.setPageFrom(6);
        when(nodes.getTaskDocumentMetadataByCriteria(any(), any())).thenReturn(new PageImpl<>(List.of(input)));
        var answer = oldAnswer(26);
        answer.getNodeValue().setNodeDocumentId(input.getTaskNodeId());
        when(nodes.getExistingAnswerNodesLite(any())).thenReturn(List.of(answer));
        assertThat(reader.read().getExistingAnswers()).isEmpty();
        assertThat(reader.read().getExistingAnswers()).containsExactly(answer);
        assertThat(reader.read().getPageFrom()).isEqualTo(46);
        assertThat(reader.read()).isNull();
        verify(nodes).getExistingAnswerNodesLite(any());
    }

    @Test
    void requestedPagesAreLimitedToTheDocumentRange() throws Exception {
        var reader = new DocumentDigitizationReader(nodes);
        reader.setPageSize(10);
        setField(reader, "docPageChunkSize", 20);
        var params = new JobParametersBuilder(job.getJobParameters())
                .addLong("pageFrom", 3L).addLong("pageTo", 5L).toJobParameters();
        reader.beforeStep(new StepExecution(1L, "step", new JobExecution(2L, job.getJobInstance(), params)));
        var input = input();
        document.setNumberOfPages(10);
        input.setPageFrom(4);
        input.setPageTo(7);
        when(nodes.getTaskDocumentMetadataByCriteria(any(), any())).thenReturn(new PageImpl<>(List.of(input)));
        var range = reader.read();
        assertThat(range.getPageFrom()).isEqualTo(4);
        assertThat(range.getPageTo()).isEqualTo(5);
        assertThat(reader.read()).isNull();
    }

    private DocumentDigitizationProcessor processor() {
        var processor = new DocumentDigitizationProcessor(mock(TaskService.class),
                mock(ProjectService.class), downloads, digitization, Runnable::run);
        setField(processor, "task", new Task());
        setField(processor, "project", new Project());
        processor.beforeStep(new StepExecution(1L, "digitize", job));
        when(downloads.getFileExtension(anyString())).thenReturn("pdf");
        when(downloads.isPagedFormat("pdf")).thenReturn(true);
        return processor;
    }

    @Test
    void renderingIoFailuresAreNotFilteredOut() throws Exception {
        var processor = processor();
        when(downloads.printDocumentPages(any(), any(), any())).thenThrow(new IOException("Disk full"));
        assertThatThrownBy(() -> processor.process(input())).isInstanceOf(IOException.class);
    }

    @Test
    void partialDigitizationWritesOnlyThePageThatSucceeded() throws Exception {
        var processor = processor();
        when(digitization.digitizePage(any(), any(), any(), any(), any(), anyInt(), anyInt(), any(), any()))
                .thenReturn("replacement").thenThrow(new IllegalStateException("model error"));
        var result = processor.process(input());
        assertThat(result.getNewAnswers()).hasSize(1);
        var step = new StepExecution(1L, "digitize", job);
        step.setStatus(BatchStatus.STOPPED);
        assertThat(processor.afterStep(step)).isNull();
        assertThat(step.getStatus()).isEqualTo(BatchStatus.STOPPED);
    }

    private TaskNode oldAnswer(int order) {
        TaskNode old = new TaskNode();
        old.setId(UUID.randomUUID());
        old.setCreatedAt(Instant.EPOCH);
        old.setNodeValue(TaskNodeValueDTO.builder().order(order).build());
        return old;
    }

    @Test
    void restartSkipsCommittedPagesAndCountsFailedPages() throws Exception {
        var processor = processor();
        TaskNode saved = oldAnswer(1);
        when(digitization.digitizePage(any(), any(), any(), any(), any(), anyInt(), anyInt(), any(), any()))
                .thenThrow(new IllegalStateException("model error"));
        var result = processor.process(input(saved));
        verify(digitization).digitizePage(any(), any(), any(), any(), any(), eq(1), anyInt(), any(), any());
        assertThat(result).isNull(); // no replacement, no write, no progress credited
        var step = new StepExecution(1L, "digitize", job);
        step.setStatus(BatchStatus.COMPLETED);
        processor.afterStep(step);
        assertThat(step.getStatus()).isEqualTo(BatchStatus.FAILED);
    }
}
