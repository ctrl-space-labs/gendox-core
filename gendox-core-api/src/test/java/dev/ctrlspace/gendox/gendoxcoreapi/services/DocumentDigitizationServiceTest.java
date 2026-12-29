package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.DocumentInstance;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Task;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.PageText;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.documents.DocPageToImageOptions;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletionException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.*;

class DocumentDigitizationServiceTest {

    @Test
    void autoDigitizationCanOnlyFallBackToUsableText() throws Exception {
        DownloadService downloads = mock(DownloadService.class);
        MessageService messages = mock(MessageService.class);
        when(messages.createThreadForMessage(any(), any(), any())).thenThrow(new IllegalStateException("unavailable"));
        var service = new DocumentDigitizationService(downloads, messages, null, null, null, Runnable::run);
        Project project = new Project();
        ProjectAgent agent = new ProjectAgent();
        agent.setUserId(UUID.randomUUID());
        agent.setCompletionModel(new AiModel());
        project.setProjectAgent(agent);
        DocumentInstance document = new DocumentInstance();
        document.setRemoteUrl("test.txt");
        when(downloads.readDocumentPages("test.txt", null)).thenReturn(List.of("original"), List.of("  "));

        assertEquals("original", service.digitizeDocumentToText(document, project, "extract", null));
        assertThrows(CompletionException.class, () -> service.digitizeDocumentToText(document, project, "extract", null));
    }

    @Test
    void automaticDigitizationRendersBoundedRangesAndKeepsPageOrder() throws Exception {
        DownloadService downloads = mock(DownloadService.class);
        Project project = new Project();
        ProjectAgent agent = new ProjectAgent();
        agent.setUserId(UUID.randomUUID());
        agent.setCompletionModel(new AiModel());
        project.setProjectAgent(agent);
        DocumentInstance document = new DocumentInstance();
        document.setRemoteUrl("test.pdf");
        document.setNumberOfPages(23);
        when(downloads.getFileExtension("test.pdf")).thenReturn("pdf");
        when(downloads.isPagedFormat("pdf")).thenReturn(true);
        when(downloads.printDocumentPages(eq("test.pdf"), isNull(), any())).thenAnswer(call -> {
            DocPageToImageOptions options = call.getArgument(2);
            assertTrue(options.getPageTo() - options.getPageFrom() < 8);
            return java.util.stream.IntStream.rangeClosed(options.getPageFrom(), options.getPageTo())
                    .mapToObj(page -> "image" + page).toList();
        });
        var pages = java.util.stream.IntStream.range(0, 23).mapToObj(page -> new PageText("text" + page, 0)).toList();
        when(downloads.readDocumentPageTexts(eq("test.pdf"), isNull(), anyInt(), anyInt())).thenAnswer(call ->
                pages.subList(call.getArgument(2), (int) call.getArgument(3) + 1));
        MessageService messages = mock(MessageService.class);
        when(messages.createThreadForMessage(any(), any(), any())).thenThrow(new IllegalStateException("offline"));
        var service = new DocumentDigitizationService(downloads, messages, null, null, null, Runnable::run);
        assertEquals(String.join("\n\n", pages.stream().map(PageText::text).toList()),
                service.digitizeDocumentToText(document, project, "extract", null));
    }

    @Test
    void shouldUsePrintedPage_nullTask_defaultsToTrue() {
        assertTrue(DocumentDigitizationService.shouldUsePrintedPage(null));
        assertFalse(DocumentDigitizationService.shouldUsePageText(null));
    }

    @Test
    void shouldUsePrintedPage_bothFlagsNull_defaultsToImagesOnly() {
        Task task = new Task();
        assertTrue(DocumentDigitizationService.shouldUsePrintedPage(task));
        assertFalse(DocumentDigitizationService.shouldUsePageText(task));
    }

    @Test
    void shouldUsePrintedPage_imageOnlyMode() {
        Task task = new Task();
        task.setUsePrintedPage(true);
        task.setUsePageText(false);
        assertTrue(DocumentDigitizationService.shouldUsePrintedPage(task));
        assertFalse(DocumentDigitizationService.shouldUsePageText(task));
    }

    @Test
    void shouldUsePrintedPage_textOnlyMode() {
        Task task = new Task();
        task.setUsePrintedPage(false);
        task.setUsePageText(true);
        assertFalse(DocumentDigitizationService.shouldUsePrintedPage(task));
        assertTrue(DocumentDigitizationService.shouldUsePageText(task));
    }

    @Test
    void shouldUsePrintedPage_bothEnabled() {
        Task task = new Task();
        task.setUsePrintedPage(true);
        task.setUsePageText(true);
        assertTrue(DocumentDigitizationService.shouldUsePrintedPage(task));
        assertTrue(DocumentDigitizationService.shouldUsePageText(task));
    }

    @Test
    void hasTextLayer_needsEnoughVisibleText() {
        String text = "a".repeat(DocumentDigitizationService.MIN_TEXT_LAYER_CHARACTERS);

        assertTrue(DocumentDigitizationService.hasTextLayer(new PageText(text, text.length())));
        assertFalse(DocumentDigitizationService.hasTextLayer(new PageText("Invoice 42", 9)));
    }

    @Test
    void hasTextLayer_invisibleOcrLayerIsNotOne() {
        String text = "a".repeat(1000);

        assertFalse(DocumentDigitizationService.hasTextLayer(new PageText(text, 0)));
    }

    @Test
    void hasTextLayer_unmappedGlyphsAreNotReadable() {
        String text = "a".repeat(300) + "\uFFFD".repeat(100);

        assertFalse(DocumentDigitizationService.hasTextLayer(new PageText(text, 400)));
    }

    @Test
    void thinksMoreThanDigitizationNeeds_onlyLowersTheEffort() {
        assertTrue(DocumentDigitizationService.thinksMoreThanDigitizationNeeds(model(true, "medium")));
        assertTrue(DocumentDigitizationService.thinksMoreThanDigitizationNeeds(model(true, "high")));
        assertFalse(DocumentDigitizationService.thinksMoreThanDigitizationNeeds(model(true, "low")));
        assertFalse(DocumentDigitizationService.thinksMoreThanDigitizationNeeds(model(true, "none")));
        assertFalse(DocumentDigitizationService.thinksMoreThanDigitizationNeeds(model(false, "medium")));
    }

    private static AiModel model(boolean supportsReasoning, String defaultEffort) {
        AiModel model = new AiModel();
        model.setSupportsReasoning(supportsReasoning);
        model.setDefaultReasoningEffort(defaultEffort);
        return model;
    }
}
