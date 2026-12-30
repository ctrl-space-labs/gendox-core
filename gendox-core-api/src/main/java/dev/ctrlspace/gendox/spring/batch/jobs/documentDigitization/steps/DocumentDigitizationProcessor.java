package dev.ctrlspace.gendox.spring.batch.jobs.documentDigitization.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxRuntimeException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.ProcessingFailures;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.DocPageToImageOptions;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.PageText;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.*;
import dev.ctrlspace.gendox.gendoxcoreapi.services.*;
import dev.ctrlspace.gendox.spring.batch.jobs.common.TaskAnswerProcessor;
import org.slf4j.Logger;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Component
@StepScope
public class DocumentDigitizationProcessor extends TaskAnswerProcessor implements ItemProcessor<TaskDocumentMetadataDTO, TaskAnswerBatchDTO> {

    private static final Logger logger = org.slf4j.LoggerFactory.getLogger(DocumentDigitizationProcessor.class);
    private final DownloadService downloadService;
    private final ProjectService projectService;
    private final TaskExecutor asyncDigitizationLlmCompletionsExecutor;

    private final DocumentDigitizationService documentDigitizationService;

    private TaskService taskService;

    private Project project;
    private Task task;

    @Value("${gendox.batch-jobs.document-digitization.job.thread-pool-size}")
    private int documentWorkers = 1;
    private String currentFilePrefix;

    @Autowired
    public DocumentDigitizationProcessor(TaskService taskService,
                                         ProjectService projectService,
                                         DownloadService downloadService,
                                         DocumentDigitizationService documentDigitizationService,
                                         TaskExecutor asyncDigitizationLlmCompletionsExecutor) {
        this.taskService = taskService;
        this.downloadService = downloadService;
        this.projectService = projectService;
        this.documentDigitizationService = documentDigitizationService;
        this.asyncDigitizationLlmCompletionsExecutor = asyncDigitizationLlmCompletionsExecutor;
    }


    @Override
    public TaskAnswerBatchDTO process(TaskDocumentMetadataDTO documentMetadata) throws Exception {

        String promptPreview = documentMetadata.getPrompt() == null || documentMetadata.getPrompt().length() <= 100
                ? documentMetadata.getPrompt()
                : documentMetadata.getPrompt().substring(0, 100) + "...";
        logger.info(
                "Processing document metadata: taskNodeId={}, prompt={}, pageFrom={}, pageTo={}, allPages={}",
                documentMetadata.getTaskNodeId(),
                promptPreview,
                documentMetadata.getPageFrom(),
                documentMetadata.getPageTo(),
                documentMetadata.getAllPages()
        );

        TaskNode documentNode = documentMetadata.getTaskNode();
        if (documentNode.getDocumentId() == null) {
            return null;
        }

        // each job run for a single task and project
        if (task == null) {
            task = taskService.getTaskById(documentNode.getTaskId());
        }
        if (project == null) {
            project = projectService.getProjectById(task.getProjectId());
            // lazy load child collections
            project.getProjectAgent().getAiTools().size();
        }

        DocumentInstance documentInstance = documentMetadata.getDocumentInstance();


        Integer totalPagesRaw = documentInstance.getNumberOfPages();
        int totalPages = (totalPagesRaw != null && totalPagesRaw > 0) ? totalPagesRaw : 1;

        int startPage = 0;
        int endPage = totalPages - 1;
        Integer pageFromParam = documentMetadata.getPageFrom();
        Integer pageToParam = documentMetadata.getPageTo();

        if (pageFromParam != null) {
            startPage = Math.max(0, pageFromParam - 1); // Convert from 1-based to 0-based
        }

        if (pageToParam != null) {
            endPage = Math.min(totalPages - 1, pageToParam - 1); // Convert from 1-based to 0-based
        }

        if (startPage > endPage) {
            logger.warn("Invalid page range: pageFrom {} is greater than pageTo {} for document {}",
                    startPage + 1, endPage + 1, documentInstance.getId());
            return null;
        }

        List<Integer> pagesToProcess = IntStream.rangeClosed(startPage, endPage)
                .filter(i -> !documentMetadata.getDigitizedPages().contains(i + 1))
                .boxed()
                .toList();

        if (pagesToProcess.isEmpty()) {
            logger.info("Nothing to generate for documentNode {}: all pages in range [{}, {}] already have answers.",
                    documentNode.getId(), startPage + 1, endPage + 1);
            return null;
        }

        PageContent content;
        try {
            String extension = downloadService.getFileExtension(documentInstance.getRemoteUrl());
            if (downloadService.isPagedFormat(extension)) {
                Path file = downloadDocument(documentInstance);
                content = loadPagedContent(documentInstance, pagesToProcess, file);
            } else {
                content = loadSingleDocument(documentInstance, extension);
            }
        } catch (Exception e) {
            recordFailure(documentInstance.getId(), e); // rethrows the errors that must stop the job
            return null;
        }

        String digitizationPrompt = DocumentDigitizationService.composeDigitizationPrompt(
                task.getTaskPrompt(),
                documentMetadata.getPrompt(),
                DocumentDigitizationService.DEFAULT_DIGITIZATION_PROMPT);

        int finalTotalPages = totalPages;
        List<CompletableFuture<AnswerCreationDTO>> completionFutures = pagesToProcess.stream()
                .map(pageIndex -> getCompletionAnswerFuture(
                        digitizationPrompt,
                        documentNode,
                        documentInstance,
                        pageIndex,
                        finalTotalPages,
                        content.images(),
                        content.texts(),
                        content.pageOffset()))
                .toList();


        List<AnswerCreationDTO> newAnswers = completionFutures.stream()
                .map(CompletableFuture::join)
                .filter(Objects::nonNull)
                .collect(Collectors.toList());

        logger.debug("Processing document node: {}, instance id: {}, prompt: {}",
                documentNode.getId(), documentInstance.getId(), promptPreview);

        return answers(pagesToProcess.size(), newAnswers);
    }

    private record PageContent(List<String> images, List<String> texts, int pageOffset) {}

    // Serialize the cache check and download within this step. Rendering and model calls run outside the lock.
    private synchronized Path downloadDocument(DocumentInstance document) throws GendoxException, IOException {
        String prefix = TempFileCleanupListener.jobPrefix(stepExecution) + document.getId();
        // Parallel workers can still be reading a previous file. In that case the step listener owns cleanup.
        if (documentWorkers == 1 && !prefix.equals(currentFilePrefix)) {
            if (currentFilePrefix != null) {
                downloadService.deleteTempFiles(currentFilePrefix);
            }
            currentFilePrefix = prefix;
        }
        return downloadService.downloadToTemp(document.getRemoteUrl(), prefix);
    }

    private PageContent loadPagedContent(DocumentInstance documentInstance, List<Integer> pagesToProcess,
                                         Path tempFilePath) throws Exception {
        boolean loadImages = DocumentDigitizationService.shouldUsePrintedPage(task);
        boolean loadTexts = DocumentDigitizationService.shouldUsePageText(task);

        int first = pagesToProcess.getFirst();
        int last = pagesToProcess.getLast();
        List<String> images = List.of();
        List<String> texts = List.of();
        if (loadImages) {
            DocPageToImageOptions printOptions = DocPageToImageOptions.builder()
                    .minSide(2560)
                    .imageSharpen(0f)
                    .pageFrom(first)
                    .pageTo(last)
                    .build();
            images = downloadService.printDocumentPages(documentInstance.getRemoteUrl(), tempFilePath, printOptions);
        }

        if (loadTexts) {
            texts = downloadService.readDocumentPageTexts(documentInstance.getRemoteUrl(), tempFilePath, first, last)
                    .stream().map(PageText::text).toList();
        }

        return new PageContent(images, texts, first);
    }

    private PageContent loadSingleDocument(DocumentInstance documentInstance, String ext) throws Exception {
        boolean loadImages = DocumentDigitizationService.shouldUsePrintedPage(task);
        boolean loadTexts = DocumentDigitizationService.shouldUsePageText(task);

        if (downloadService.isImageFile(ext)) {
            List<String> images = loadImages
                    ? List.of(downloadService.readDocumentImageToBase64(documentInstance.getRemoteUrl()))
                    : List.of();
            return new PageContent(images, List.of(), 0);
        }

        List<String> texts = loadTexts ? downloadService.readDocumentPages(documentInstance.getRemoteUrl()) : List.of();
        return new PageContent(List.of(), texts, 0);
    }

    private CompletableFuture<AnswerCreationDTO> getCompletionAnswerFuture(String prompt,
                                                                           TaskNode documentNode,
                                                                           DocumentInstance documentInstance,
                                                                           int pageIndex,
                                                                           int totalPages,
                                                                           List<String> pageImages,
                                                                           List<String> pageTexts,
                                                                           int pageOffset) {
        return CompletableFuture.supplyAsync(() -> {
            if (stepExecution.getJobExecution().isStopping()) {
                return null; // the pages already started are saved, the rest are left for the next run
            }
            int index = pageIndex - pageOffset;
            if (index < pageImages.size() && pageImages.get(index) == null) {
                return null; // the page could not be rendered: skip it
            }
            String pageImage = index < pageImages.size() ? pageImages.get(index) : null;
            String pageText = index < pageTexts.size() ? pageTexts.get(index) : null;

            String responseText;
            try {
                responseText = documentDigitizationService.digitizePage(
                        prompt,
                        documentInstance,
                        project,
                        task,
                        documentNode,
                        pageIndex,
                        totalPages,
                        pageText,
                        pageImage);
            } catch (Exception e) {
                throw new GendoxRuntimeException(
                        org.springframework.http.HttpStatus.INTERNAL_SERVER_ERROR,
                        "DIGITIZATION_FAILED",
                        "Failed to digitize page " + (pageIndex + 1) + ": " + e.getMessage(), e);
            }

            return AnswerCreationDTO.builder()
                    .documentNode(documentNode)
                    .newAnswer(TaskNodeDTO.builder()
                            .nodeType("ANSWER")
                            .taskId(task.getId())
                            .nodeValue(TaskNodeValueDTO.builder()
                                    .message(responseText)
                                    .order(pageIndex + 1)
                                    .nodeDocumentId(documentNode.getId())
                                    .build())
                            .documentId(documentNode.getDocumentId())
                            .build())
                    .build();
        }, asyncDigitizationLlmCompletionsExecutor)
        .handle((newPage, throwable) -> {
            if (throwable != null) {
                if (ProcessingFailures.isCritical(throwable)) {
                    throw new CompletionException(throwable);
                }
                logger.error("Failed to get completion for docNode {}, page {}: ",
                        documentNode.getId(), pageIndex + 1, throwable);
                return null;
            }
            return newPage;
        });
    }
}
