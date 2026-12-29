package dev.ctrlspace.gendox.gendoxcoreapi.configuration;


import dev.ctrlspace.gendox.gendoxcoreapi.model.DocumentInstance;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.DocumentInstanceDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.IntegratedFileDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ProjectIntegrationDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TempIntegrationFileCheckService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TypeService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.UploadService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.IntegrationManager;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.DocumentUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.IntegrationTypesConstants;
import dev.ctrlspace.gendox.spring.batch.services.SplitterAndTrainingBatchService;
import dev.ctrlspace.gendox.spring.batch.services.SplitterBatchService;
import dev.ctrlspace.gendox.spring.batch.services.TrainingBatchService;
import io.micrometer.observation.annotation.Observed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.JobExecution;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.integration.annotation.InboundChannelAdapter;
import org.springframework.integration.annotation.ServiceActivator;
import org.springframework.integration.config.EnableIntegration;
import org.springframework.integration.dsl.MessageChannels;
import org.springframework.integration.endpoint.MethodInvokingMessageSource;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.MessagingException;
import org.springframework.integration.core.MessageSource;
import org.springframework.integration.annotation.Poller;
import org.springframework.messaging.Message;

import java.io.File;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;


@Configuration
@EnableIntegration
public class IntegrationConfiguration {

    Logger logger = LoggerFactory.getLogger(IntegrationConfiguration.class);

    @Value("${gendox.integrations.poller}")
    private long pollerDelay;

    private IntegrationManager integrationManager;
    private UploadService uploadService;
    private ProjectService projectService;
    private SplitterBatchService splitterBatchService;
    private TrainingBatchService trainingBatchService;
    private SplitterAndTrainingBatchService splitterAndTrainingBatchService;
    private TypeService typeService;
    private DocumentUtils documentUtils;
    private TempIntegrationFileCheckService tempIntegrationFileCheckService;


    @Autowired
    public IntegrationConfiguration(IntegrationManager integrationManager,
                                    UploadService uploadService,
                                    ProjectService projectService,
                                    SplitterBatchService splitterBatchService,
                                    TrainingBatchService trainingBatchService,
                                    TypeService typeService,
                                    DocumentUtils documentUtils,
                                    TempIntegrationFileCheckService tempIntegrationFileCheckService,
                                    SplitterAndTrainingBatchService splitterAndTrainingBatchService) {
        this.integrationManager = integrationManager;
        this.uploadService = uploadService;
        this.projectService = projectService;
        this.splitterBatchService = splitterBatchService;
        this.trainingBatchService = trainingBatchService;
        this.typeService = typeService;
        this.documentUtils = documentUtils;
        this.tempIntegrationFileCheckService = tempIntegrationFileCheckService;
        this.splitterAndTrainingBatchService = splitterAndTrainingBatchService;
    }


    //     Define the MessageSource
    @Bean
    @InboundChannelAdapter(value = "integrationChannel", poller = @Poller(fixedDelay = "${gendox.integrations.poller}"))
    public MessageSource<?> integrationMessageSource() {
        MethodInvokingMessageSource source = new MethodInvokingMessageSource();
        source.setObject(integrationManager);
        source.setMethodName("dispatchToIntegrationServices");
        return source;
    }

    // Define the Message Channel
    @Bean
    public MessageChannel integrationChannel() {
        return MessageChannels.direct().getObject();
    }

    // Define the Service Activator
    @Bean
    @ServiceActivator(inputChannel = "integrationChannel")
    @Observed(name = "integrationConfiguration.integrationHandler",
            contextualName = "integrationHandler-integrationConfiguration")
    public MessageHandler integrationHandler() {
        return new MessageHandler() {
            @Override
            public void handleMessage(Message<?> message) throws MessagingException {

                // Integration handling logic
                logger.debug("Received integration message for processing: {}", message);


                Map<ProjectIntegrationDTO, List<IntegratedFileDTO>> map = (Map<ProjectIntegrationDTO, List<IntegratedFileDTO>>) message.getPayload();
                // only projects with auto-processing on; the others wait for Process now, as with an upload
                Set<UUID> projectsToProcess = new LinkedHashSet<>();

                for (Map.Entry<ProjectIntegrationDTO, List<IntegratedFileDTO>> entry : map.entrySet()) {
                    ProjectIntegrationDTO projectIntegrationDTO = entry.getKey();
                    List<IntegratedFileDTO> integratedFilesDTO = entry.getValue();

                    try {
                        Project project = projectService.getProjectById(projectIntegrationDTO.getProjectId());

                        for (IntegratedFileDTO file : integratedFilesDTO) {
                            if (Boolean.TRUE.equals(project.getAutoTraining())) {
                                projectsToProcess.add(project.getId());
                            }
                            try {
                                // handle uploaded files
                                if (file.getMultipartFile() != null) {
                                    logger.debug("Uploading document: {} for project: {}", file.getMultipartFile().getName(), project.getId());
                                    uploadService.uploadFile(file.getMultipartFile(), project.getOrganizationId(), project.getId());
                                    logger.debug("Uploaded document: {} successfully", file.getMultipartFile().getName());
                                } else {  // handle external files that the content is not downloaded here
                                    logger.debug("Upserting extrernal document Instance: {} for project: {}", file.getExternalFile().getContentId(), project.getId());

                                    DocumentInstanceDTO documentInstanceDTO = DocumentInstanceDTO
                                            .builder()
                                            .organizationId(project.getOrganizationId())
                                            .remoteUrl(file.getExternalFile().getRemoteUrl())
                                            .contentId(file.getExternalFile().getContentId())
                                            .fileType(file.getExternalFile().getFileType())
                                            .title(file.getExternalFile().getTitle())
                                            .documentIsccCode(documentUtils.getISCCCodeForApiIntegrationFile())
                                            .build();

                                    uploadService.upsertDocumentInstance(project.getId(), documentInstanceDTO, false, null);
                                    logger.debug("extrernal document uploaded document: {} successfully", file.getExternalFile().getContentId());

                                }

                            } catch (Exception e) {
                                logger.error("Error uploading document");
                                e.printStackTrace();
                            }
                        }
                    } catch (Exception e) {
                        logger.error("Error fetching project: {}", e.getMessage(), e);
                        throw new RuntimeException(e);
                    }


                    // Delete all the files in the temp directory table
                    if (projectIntegrationDTO.getIntegration().getIntegrationType().getName().equals(IntegrationTypesConstants.API_INTEGRATION)) {
                        tempIntegrationFileCheckService.deleteTempIntegrationFileChecksByIntegrationId(projectIntegrationDTO.getIntegration().getId());
                        logger.debug("Deleted TempIntegrationFileChecks for integration: {}", projectIntegrationDTO.getIntegration().getId());
                    }

                    if (typeService.getIntegrationTypeByName(IntegrationTypesConstants.GIT_INTEGRATION).equals(projectIntegrationDTO.getIntegration().getIntegrationType())) {
                        // Delete all the directory files except the .git folder
                        deleteDirectoryFiles(projectIntegrationDTO.getIntegration().getDirectoryPath());
                        logger.debug("Deleted files in directory: {}", projectIntegrationDTO.getIntegration().getDirectoryPath());
                    }


                }

                for (UUID projectId : projectsToProcess) {
                    try {
                        logger.debug("Starting splitter and training jobs for project: {}", projectId);
                        JobExecution splitterAndTrainingJobExecution = splitterAndTrainingBatchService.runSplitterAndTraining(projectId);
                        logger.debug("Splitter and training job status: {}", splitterAndTrainingJobExecution.getStatus());
                    } catch (Exception e) {
                        // the other projects still run
                        logger.error("Splitter and training could not run for project {}: {}", projectId, e.getMessage(), e);
                    }
                }

            }
        };
    }

    private void deleteDirectoryFiles(String directoryPath) {
        File directory = new File(directoryPath);
        if (directory.isDirectory()) {
            File[] files = directory.listFiles();
            if (files != null) {
                for (File file : files) {
                    // Skip hidden files and directories (like .git)
                    if (!file.isHidden()) {
                        if (file.isDirectory()) {
                            deleteDirectoryFiles(file.getAbsolutePath()); // Recursive delete for subdirectories
                        } else {
                            file.delete(); // Delete visible files
                        }
                    }
                }
            }
        }
    }


}

