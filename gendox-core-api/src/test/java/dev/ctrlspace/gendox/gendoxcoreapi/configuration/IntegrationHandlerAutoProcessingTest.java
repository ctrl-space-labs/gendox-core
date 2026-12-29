package dev.ctrlspace.gendox.gendoxcoreapi.configuration;

import dev.ctrlspace.gendox.gendoxcoreapi.model.Integration;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.IntegratedFileDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ProjectIntegrationDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TempIntegrationFileCheckService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TypeService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.UploadService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.IntegrationManager;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.DocumentUtils;
import dev.ctrlspace.gendox.spring.batch.services.SplitterAndTrainingBatchService;
import dev.ctrlspace.gendox.spring.batch.services.SplitterBatchService;
import dev.ctrlspace.gendox.spring.batch.services.TrainingBatchService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.launch.JobRestartException;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.mock.web.MockMultipartFile;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

/**
 * Files an integration brings are always stored, but split and trained only in projects with auto-processing on,
 * the same as uploaded files.
 */
class IntegrationHandlerAutoProcessingTest {

    private final UploadService uploadService = mock(UploadService.class);
    private final ProjectService projectService = mock(ProjectService.class);
    private final TypeService typeService = mock(TypeService.class);
    private final SplitterAndTrainingBatchService splitterAndTraining = mock(SplitterAndTrainingBatchService.class);

    private IntegrationConfiguration configuration;

    @BeforeEach
    void setUp() throws Exception {
        configuration = new IntegrationConfiguration(mock(IntegrationManager.class), uploadService, projectService,
                mock(SplitterBatchService.class), mock(TrainingBatchService.class), typeService,
                mock(DocumentUtils.class), mock(TempIntegrationFileCheckService.class), splitterAndTraining);
        when(typeService.getIntegrationTypeByName(any())).thenReturn(type("GIT_INTEGRATION"));
        JobExecution execution = mock(JobExecution.class);
        when(splitterAndTraining.runSplitterAndTraining(any(UUID.class))).thenReturn(execution);
    }

    @Test
    void autoProcessingOffStoresTheFileWithoutProcessingIt() throws Exception {
        Project off = project(false);
        Project unset = project(null);

        handle(files(off, 1), files(unset, 1));

        verify(uploadService).uploadFile(any(), any(), eq(off.getId()));
        verify(uploadService).uploadFile(any(), any(), eq(unset.getId()));
        verifyNoInteractions(splitterAndTraining);
    }

    @Test
    void onlyTheProjectWithAutoProcessingOnIsProcessedAndOnce() throws Exception {
        Project on = project(true);
        Project off = project(false);

        handle(files(on, 2), files(off, 1));

        verify(uploadService, times(2)).uploadFile(any(), any(), eq(on.getId()));
        verify(splitterAndTraining).runSplitterAndTraining(on.getId());
        verifyNoMoreInteractions(splitterAndTraining);
    }

    @Test
    void noNewFilesStartNothing() throws Exception {
        handle(files(project(true), 0));

        verifyNoInteractions(splitterAndTraining);
    }

    @Test
    void oneProjectsFailureDoesNotStopTheOthers() throws Exception {
        Project first = project(true);
        Project second = project(true);
        when(splitterAndTraining.runSplitterAndTraining(first.getId())).thenThrow(new JobRestartException("could not start"));

        handle(files(first, 1), files(second, 1));

        verify(splitterAndTraining).runSplitterAndTraining(second.getId());
    }

    @SafeVarargs
    private void handle(Map.Entry<ProjectIntegrationDTO, List<IntegratedFileDTO>>... entries) {
        Map<ProjectIntegrationDTO, List<IntegratedFileDTO>> payload = new LinkedHashMap<>();
        for (var entry : entries) {
            payload.put(entry.getKey(), entry.getValue());
        }
        configuration.integrationHandler().handleMessage(MessageBuilder.withPayload(payload).build());
    }

    private Map.Entry<ProjectIntegrationDTO, List<IntegratedFileDTO>> files(Project project, int count) {
        Integration integration = new Integration();
        integration.setIntegrationType(type("AWS_S3_INTEGRATION"));
        ProjectIntegrationDTO key = ProjectIntegrationDTO.builder().projectId(project.getId()).integration(integration).build();
        List<IntegratedFileDTO> files = IntStream.range(0, count)
                .mapToObj(i -> IntegratedFileDTO.builder()
                        .multipartFile(new MockMultipartFile("book-" + i + ".pdf", new byte[]{1}))
                        .build())
                .toList();
        return Map.entry(key, files);
    }

    private Project project(Boolean autoTraining) throws Exception {
        Project project = new Project();
        project.setId(UUID.randomUUID());
        project.setOrganizationId(UUID.randomUUID());
        project.setAutoTraining(autoTraining);
        when(projectService.getProjectById(project.getId())).thenReturn(project);
        return project;
    }

    private static Type type(String name) {
        Type type = new Type();
        type.setName(name);
        return type;
    }
}
