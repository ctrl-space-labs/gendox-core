package dev.ctrlspace.gendox.spring.batch.jobs.splitter.steps;

import com.knuddels.jtokkit.Encodings;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.DocumentInstance;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import dev.ctrlspace.gendox.gendoxcoreapi.services.*;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CryptographyUtils;
import dev.ctrlspace.gendox.integrations.gendox.api.services.GendoxAPIIntegrationService;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.test.util.ReflectionTestUtils;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/**
 * The splitter's processor turns one document into its sections' text, or returns null for a
 * document that has not changed since it was last split (Spring Batch "filters" it).
 */
class DocumentSplitterProcessorTest {

    private final ProjectAgentService projectAgentService = mock(ProjectAgentService.class);
    private final DocumentDigitizationService digitizationService = mock(DocumentDigitizationService.class);
    private final DownloadService downloadService = mock(DownloadService.class);
    private final CryptographyUtils cryptographyUtils = mock(CryptographyUtils.class);
    private final SplitFileService splitFileService = mock(SplitFileService.class);

    private DocumentSplitterProcessor processor;
    private DocumentInstance document;

    @TempDir
    Path tempDir;

    @BeforeEach
    void setUp() throws Exception {
        processor = new DocumentSplitterProcessor(projectAgentService,
                digitizationService, downloadService, mock(GendoxAPIIntegrationService.class), cryptographyUtils,
                mock(ApiKeyService.class), mock(OrganizationWebSiteService.class),
                Encodings.newDefaultEncodingRegistry(), splitFileService);
        ReflectionTestUtils.setField(processor, "entityManager", mock(EntityManager.class));
        ReflectionTestUtils.setField(processor, "skipUnchangedDocs", true);

        Type fileType = new Type();
        fileType.setName("PLAIN_TEXT_FILE");
        document = new DocumentInstance();
        document.setId(UUID.randomUUID());
        document.setOrganizationId(UUID.randomUUID());
        document.setRemoteUrl("file:/storage/report.pdf");
        document.setFileType(fileType);
        document.setDocumentSha256Hash("hash-of-the-last-split");

        Path file = Files.writeString(tempDir.resolve("report.pdf"), "content");
        when(downloadService.downloadToTemp(anyString(), anyString())).thenReturn(file);
        when(downloadService.readDocumentContent(anyString(), any())).thenReturn("plain text");
        when(digitizationService.digitizeDocumentToText(any(), any(), anyString(), any())).thenReturn("digitized text");
        when(cryptographyUtils.calculateSHA256(any(Path.class))).thenReturn("hash-of-the-file");
        when(cryptographyUtils.calculateSHA256(anyString())).thenReturn("hash-of-the-text");
        when(splitFileService.splitContent(any(), anyString())).thenReturn(List.of("a section"));
    }

    @Test
    void anImageWithoutAutoDigitizationIsStillSkipped() throws Exception {
        when(downloadService.readDocumentContent(anyString(), any()))
                .thenThrow(new GendoxException("ERROR_IMAGE_FILE_TYPE", "image", HttpStatus.UNSUPPORTED_MEDIA_TYPE));
        processor.setProjectId(UUID.randomUUID().toString());
        assertNull(processor.process(document));
    }

    @Test
    void anUnavailableDatabaseFailsImmediately() throws Exception {
        // null would mean "unchanged, nothing to do": the run would end COMPLETED and never look at it again
        reset(downloadService);
        when(downloadService.downloadToTemp(anyString(), anyString()))
                .thenThrow(new DataAccessResourceFailureException("database unavailable"));
        processor.setProjectId(UUID.randomUUID().toString());

        assertThrows(DataAccessResourceFailureException.class, () -> processor.process(document));
    }

    @Test
    void aBadDocumentDoesNotPreventTheNextOneFromSplitting() throws Exception {
        when(splitFileService.splitContent(any(), anyString()))
                .thenThrow(new GendoxException("SPLIT_FAILED", "parser error", HttpStatus.INTERNAL_SERVER_ERROR))
                .thenReturn(List.of("a section"));
        processor.setProjectId(UUID.randomUUID().toString());

        assertNull(processor.process(document));
        document.setId(UUID.randomUUID());
        document.setDocumentSha256Hash(null);
        assertNotNull(processor.process(document));
        var step = mock(StepExecution.class);
        when(step.getStatus()).thenReturn(BatchStatus.COMPLETED);
        assertEquals("PARTIAL", processor.afterStep(step).getExitCode());
        verify(step).setStatus(BatchStatus.FAILED);
    }

    @Test
    void unreadableScanKeepsItsHashAndSectionsAndTheNextDocumentRuns() throws Exception {
        digitizingAgent();
        when(digitizationService.digitizeDocumentToText(any(), any(), anyString(), any()))
                .thenThrow(new GendoxException("DOCUMENT_UNREADABLE", "no pages", HttpStatus.UNPROCESSABLE_ENTITY))
                .thenReturn("readable");

        assertNull(processor.process(document));
        assertEquals("hash-of-the-last-split", document.getDocumentSha256Hash());
        verifyNoInteractions(splitFileService);
        document.setId(UUID.randomUUID());
        assertNotNull(processor.process(document));
    }

    @Test
    void aRunForOneProjectDigitizesTheDocumentsOfAnAgentThatDigitizes() throws Exception {
        // A single project lookup supplies both the settings and the project.
        UUID projectId = UUID.randomUUID();
        digitizingAgent();
        processor.setProjectId(projectId.toString());

        processor.process(document);
        document.setId(UUID.randomUUID());
        document.setDocumentSha256Hash(null);
        processor.process(document);
        verify(projectAgentService).getAgentByProjectId(projectId);
        verify(projectAgentService, never()).getAgentByDocumentId(any());

        verify(digitizationService, times(2)).digitizeDocumentToText(eq(document), any(), anyString(), any());
    }

    @Test
    void aRunForAllProjectsSplitsTheDocuments() throws Exception {
        // integrations (git, S3, websites) start runs for all projects, and the job passes this
        // value as projectId (DocumentInstanceCriteriaJobParamsConverter)
        ProjectAgent agent = new ProjectAgent();
        agent.setAutoDigitization(false);
        when(projectAgentService.getAgentByDocumentId(any())).thenReturn(agent);
        processor.setProjectId(JobExecutionParamConstants.ALL_PROJECTS);

        DocumentSectionDTO split = processor.process(document);

        assertNotNull(split, "the document is split, not skipped");
        verify(splitFileService).splitContent(eq(agent), anyString());
    }

    @Test
    void aRunForAllProjectsDigitizesTheDocumentsOfAnAgentThatDigitizes() throws Exception {
        // the same document must be read the same way in both kinds of run
        digitizingAgent();
        processor.setProjectId(JobExecutionParamConstants.ALL_PROJECTS);

        processor.process(document);

        verify(digitizationService).digitizeDocumentToText(eq(document), any(), anyString(), any());
    }

    @Test
    void matchingFullObjectChecksumAvoidsDownloadingAndDigitizing() throws Exception {
        digitizingAgent();
        when(downloadService.matchesChecksum(document.getRemoteUrl(), document.getDocumentSha256Hash())).thenReturn(true);
        assertNull(processor.process(document));
        verify(downloadService, never()).downloadToTemp(any(), any());
        verifyNoInteractions(digitizationService);
    }

    @Test
    void missingChecksumStillVerifiesTheFileAndSkipsUnchangedContent() throws Exception {
        digitizingAgent();
        document.setDocumentSha256Hash("hash-of-the-file");
        assertNull(processor.process(document));
        verify(downloadService).downloadToTemp(eq(document.getRemoteUrl()), any());
        verifyNoInteractions(digitizationService);
    }

    private void digitizingAgent() {
        ProjectAgent agent = new ProjectAgent();
        agent.setAutoDigitization(true);
        when(projectAgentService.getAgentByProjectId(any())).thenReturn(agent);
        when(projectAgentService.getAgentByDocumentId(any())).thenReturn(agent);
    }
}
