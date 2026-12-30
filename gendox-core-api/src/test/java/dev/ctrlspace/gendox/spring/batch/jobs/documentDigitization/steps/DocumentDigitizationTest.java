package dev.ctrlspace.gendox.spring.batch.jobs.documentDigitization.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.PageText;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskDocumentMetadataDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParametersBuilder;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.core.io.Resource;
import org.springframework.core.io.ResourceLoader;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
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

    private TaskDocumentMetadataDTO input(Integer... existing) {
        node.setId(UUID.randomUUID());
        node.setTaskId(UUID.randomUUID());
        node.setDocumentId(UUID.randomUUID());
        document.setNumberOfPages(2);
        document.setRemoteUrl("test.pdf");
        return TaskDocumentMetadataDTO.builder().digitizedPages(Set.of(existing)).taskNode(node).documentInstance(document).taskNodeId(node.getId()).build();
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
        when(nodes.getDigitizedPages(any(), any())).thenReturn(Map.of(node.getId(), Set.of(26)));
        assertThat(reader.read().getDigitizedPages()).containsExactly(26);
        assertThat(reader.read().getDigitizedPages()).containsExactly(26);
        assertThat(reader.read().getPageFrom()).isEqualTo(46);
        verify(nodes).getTaskDocumentMetadataByCriteria(any(), argThat(page ->
                page.getSort().equals(Sort.by("documentId", "id"))));
        assertThat(reader.read()).isNull();
        verify(nodes).getDigitizedPages(any(), eq(List.of(node.getId())));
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
    void cleanupLeavesOtherJobsWithTheSameLeadingDigitsAlone(@TempDir Path temp) throws Exception {
        when(downloads.getTempDir()).thenReturn(temp);
        doCallRealMethod().when(downloads).deleteTempFiles(anyString());
        Path own = Files.createFile(temp.resolve("digitization-instance-id-1-document.pdf"));
        Path other = Files.createFile(temp.resolve("digitization-instance-id-12-document.pdf"));
        new TempFileCleanupListener(downloads).afterStep(new StepExecution(1L, "digitize", job));
        assertThat(own).doesNotExist();
        assertThat(other).exists();
    }

    @Test
    void oneDownloadAcrossRangesAndNodesThenReleaseBeforeTheNextBook(@TempDir Path temp) throws Exception {
        var processor = processor();
        ResourceLoader storage = mock(ResourceLoader.class);
        Resource first = mock(Resource.class);
        Resource second = mock(Resource.class);
        when(storage.getResource("test.pdf")).thenReturn(first);
        when(storage.getResource("other/test.pdf")).thenReturn(second);
        String name = "x".repeat(200) + ".pdf";
        when(first.getFilename()).thenReturn(name);
        when(second.getFilename()).thenReturn(name);
        when(first.getInputStream()).thenReturn(new ByteArrayInputStream(new byte[]{1}));
        when(second.getInputStream()).thenAnswer(call -> {
            assertThat(temp).isDirectoryNotContaining("glob:**.pdf");
            return new ByteArrayInputStream(new byte[]{2});
        });
        DownloadService files = spy(new DownloadService(storage, null, "", 2, null, null, null, null, null));
        doReturn(temp).when(files).getTempDir();
        doReturn(List.of("page")).when(files).printDocumentPages(any(), any(), any());
        setField(processor, "downloadService", files);

        var range = input();
        document.setId(node.getDocumentId());
        document.setNumberOfPages(161);
        range.setPageTo(80);
        processor.process(range);
        range.setPageFrom(81);
        range.setPageTo(160);
        processor.process(range);
        range.setPageFrom(161);
        range.setPageTo(161);
        range.setDigitizedPages(Set.of(161));
        processor.process(range);
        node.setId(UUID.randomUUID());
        range.setDigitizedPages(Set.of());
        processor.process(range);
        verify(first, times(1)).getInputStream();

        document.setRemoteUrl("other/test.pdf");
        document.setId(UUID.randomUUID());
        node.setDocumentId(document.getId());
        processor.process(range);
        verify(second).getInputStream();
        new TempFileCleanupListener(files).afterStep(new StepExecution(1L, "digitize", job));
        assertThat(temp).isEmptyDirectory();
    }

    @Test
    void parallelWorkersLeaveFilesForStepCleanup() throws Exception {
        var processor = processor();
        setField(processor, "documentWorkers", 2);
        var range = input();
        document.setId(UUID.randomUUID());
        processor.process(range);
        document.setId(UUID.randomUUID());
        processor.process(range);
        verify(downloads, never()).deleteTempFiles(any());
    }

    @Test
    void failedDownloadsStopTheStepButAMissingBookDoesNot(@TempDir Path temp) throws Exception {
        var processor = processor();
        ResourceLoader storage = mock(ResourceLoader.class);
        Resource book = mock(Resource.class);
        when(storage.getResource("test.pdf")).thenReturn(book);
        when(book.getFilename()).thenReturn("test.pdf");
        when(book.getInputStream()).thenThrow(new java.io.FileNotFoundException("missing"))
                .thenThrow(new IOException("disk full"));
        DownloadService files = spy(new DownloadService(storage, null, "", 2, null, null, null, null, null));
        doReturn(temp).when(files).getTempDir();
        setField(processor, "downloadService", files);

        assertThat(processor.process(input())).isNull();
        assertThatThrownBy(() -> processor.process(input())).isInstanceOf(IOException.class)
                .hasStackTraceContaining("disk full");
        assertThat(temp).isEmptyDirectory();
    }

    @Test
    void databaseOutageDuringPageCompletionStopsTheJob() throws Exception {
        var processor = processor();
        when(digitization.digitizePage(any(), any(), any(), any(), any(), anyInt(), anyInt(), any(), any()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        assertThatThrownBy(() -> processor.process(input())).hasRootCauseInstanceOf(DataAccessResourceFailureException.class);
    }

    @Test
    void anUnreadablePageIsSkippedAndTheOthersAreDigitized() throws Exception {
        var processor = processor();
        when(downloads.printDocumentPages(any(), any(), any())).thenReturn(Arrays.asList(null, "page2"));
        when(digitization.digitizePage(any(), any(), any(), any(), any(), anyInt(), anyInt(), any(), any()))
                .thenReturn("ok");
        assertThat(processor.process(input()).getNewAnswers()).hasSize(1);
        verify(digitization).digitizePage(any(), any(), any(), any(), any(), eq(1), eq(2), any(), eq("page2"));
        var step = new StepExecution(1L, "digitize", job);
        step.setStatus(BatchStatus.COMPLETED);
        assertThat(processor.afterStep(step).getExitCode()).isEqualTo("PARTIAL");
    }

    @Test
    void anUnreadableDocumentIsSkippedButADiskErrorStopsTheJob() throws Exception {
        var processor = processor();
        when(downloads.printDocumentPages(any(), any(), any()))
                .thenThrow(new IOException("Damaged PDF"))
                .thenThrow(new FileSystemException("temp", null, "No space left on device"));
        assertThat(processor.process(input())).isNull();
        var step = new StepExecution(1L, "digitize", job);
        step.setStatus(BatchStatus.COMPLETED);
        assertThat(processor.afterStep(step).getExitCode()).isEqualTo("PARTIAL");
        assertThatThrownBy(() -> processor.process(input())).isInstanceOf(FileSystemException.class);
    }

    @Test
    void textAndImageUseTheSamePageOnRestart() throws Exception {
        var processor = processor();
        Task task = new Task();
        task.setUsePrintedPage(true);
        task.setUsePageText(true);
        setField(processor, "task", task);
        when(downloads.printDocumentPages(any(), any(), any())).thenReturn(List.of("image2"));
        when(downloads.readDocumentPageTexts(any(), any(), eq(1), eq(1))).thenReturn(List.of(new PageText("text2", 5)));
        when(digitization.digitizePage(any(), any(), any(), any(), any(), anyInt(), anyInt(), any(), any()))
                .thenReturn("ok");
        processor.process(input(1));
        verify(digitization).digitizePage(any(), any(), any(), any(), any(), eq(1), eq(2), eq("text2"), eq("image2"));
    }

    @Test
    void plainTextAnswersSurviveReadOnlyPageLists() throws Exception {
        var processor = processor();
        var input = input();
        document.setNumberOfPages(1);
        document.setRemoteUrl("test.txt");
        Task task = new Task();
        task.setUsePageText(true);
        setField(processor, "task", task);
        when(downloads.getFileExtension("test.txt")).thenReturn("txt");
        when(downloads.readDocumentPages("test.txt")).thenReturn(List.of("text"));
        when(digitization.digitizePage(any(), any(), any(), any(), any(), eq(0), eq(1), eq("text"), isNull()))
                .thenReturn("answer");

        assertThat(processor.process(input).getNewAnswers()).hasSize(1);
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

    @Test
    void restartSkipsCommittedPagesAndCountsFailedPages() throws Exception {
        var processor = processor();
        when(digitization.digitizePage(any(), any(), any(), any(), any(), anyInt(), anyInt(), any(), any()))
                .thenThrow(new IllegalStateException("model error"));
        var result = processor.process(input(1));
        verify(digitization).digitizePage(any(), any(), any(), any(), any(), eq(1), anyInt(), any(), any());
        assertThat(result).isNull(); // no replacement, no write, no progress credited
        var step = new StepExecution(1L, "digitize", job);
        step.setStatus(BatchStatus.COMPLETED);
        processor.afterStep(step);
        assertThat(step.getStatus()).isEqualTo(BatchStatus.FAILED);
    }
}
