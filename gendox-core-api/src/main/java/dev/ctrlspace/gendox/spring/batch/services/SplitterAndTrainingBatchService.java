package dev.ctrlspace.gendox.spring.batch.services;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.DocumentInstanceCriteriaJobParamsConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.messages.postgres.QueueConsumerService.BatchResult;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.QueueMessage;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.TimePeriodDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.DocumentCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.ProjectCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ProjectService;
import dev.ctrlspace.gendox.spring.batch.jobs.common.BatchItemProcessor;
import dev.ctrlspace.gendox.spring.batch.jobs.common.InterruptedJobsResumer.JobResumed;
import dev.ctrlspace.gendox.spring.batch.jobs.common.UniqueInstanceDecider;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import dev.ctrlspace.gendox.spring.batch.utils.JobUtils;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.*;
import org.springframework.batch.core.job.*;
import org.springframework.batch.core.job.parameters.*;
import org.springframework.batch.core.launch.JobExecutionAlreadyRunningException;
import org.springframework.batch.core.launch.JobInstanceAlreadyCompleteException;
import org.springframework.batch.core.launch.JobRestartException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.Pageable;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.ObjectMapper;

import java.util.*;

@Service
public class SplitterAndTrainingBatchService {
    private final ObjectMapper objectMapper;
    private final ProjectService projectService;
    private static final Logger logger = LoggerFactory.getLogger(SplitterAndTrainingBatchService.class);

    private final JobUtils jobUtils;
    private final SplitterBatchService splitterBatchService;
    private final TrainingBatchService trainingBatchService;
    private final String documentUploadTopicName;
    private final DocumentInstanceCriteriaJobParamsConverter criteriaConverter;

    @Autowired
    public SplitterAndTrainingBatchService(
            JobUtils jobUtils,
            SplitterBatchService splitterBatchService,
            TrainingBatchService trainingBatchService,
            ObjectMapper objectMapper,
            ProjectService projectService,
            @Value("${gendox.topics.document-upload}") String documentUploadTopicName,
            DocumentInstanceCriteriaJobParamsConverter criteriaConverter) {
        this.jobUtils = jobUtils;
        this.splitterBatchService = splitterBatchService;
        this.trainingBatchService = trainingBatchService;
        this.objectMapper = objectMapper;
        this.projectService = projectService;
        this.documentUploadTopicName = documentUploadTopicName;
        this.criteriaConverter = criteriaConverter;
    }

    public JobExecution runSplitterAndTraining() throws
            JobInstanceAlreadyCompleteException, JobExecutionAlreadyRunningException,
            InvalidJobParametersException, JobRestartException, InterruptedException, GendoxException {
        return this.runSplitterAndTraining(null, null);
    }

    public JobExecution runSplitterAndTraining(@Nullable UUID projectId) throws
            JobInstanceAlreadyCompleteException, JobExecutionAlreadyRunningException,
            InvalidJobParametersException, JobRestartException, InterruptedException, GendoxException {
        return this.runSplitterAndTraining(projectId, null);
    }

    /**
     * Run the combined Splitter & Training job for a specific project, or for all projects if projectId is null.
     */
    public JobExecution runSplitterAndTraining(@Nullable UUID projectId, @Nullable TimePeriodDTO timePeriod) throws
            JobInstanceAlreadyCompleteException, JobExecutionAlreadyRunningException,
            InvalidJobParametersException, JobRestartException, InterruptedException, GendoxException {

        logger.info("Running Splitter and Training job for projectId: {}", projectId);

        JobExecution splitterExecution = splitterBatchService.runAutoSplitter(projectId, timePeriod, true);
        return runTrainingAfter(splitterExecution, projectId, timePeriod);
    }

    /** A restarted splitter no longer has the original caller waiting to launch training. */
    @Async
    @EventListener
    public void runTrainingAfter(JobResumed event) throws
            JobInstanceAlreadyCompleteException, JobExecutionAlreadyRunningException,
            InvalidJobParametersException, JobRestartException, InterruptedException, GendoxException {
        JobParameters params = event.execution().getJobParameters();
        if (!Boolean.parseBoolean(params.getString(JobExecutionParamConstants.TRAIN_AFTER_SPLIT))) {
            return;
        }
        DocumentCriteria criteria = criteriaConverter.toEntity(params);
        UUID projectId = criteria.getProjectId() == null ? null : UUID.fromString(criteria.getProjectId());
        // With no explicit range, training uses its own last successful run.
        boolean customPeriod = Boolean.parseBoolean(params.getString(JobExecutionParamConstants.OVERRIDE_DEFAULT_PERIOD));
        runTrainingAfter(event.execution(), projectId, customPeriod ? criteria.getUpdatedBetween() : null);
    }

    private JobExecution runTrainingAfter(JobExecution splitterExecution, @Nullable UUID projectId, @Nullable TimePeriodDTO timePeriod) throws
            JobInstanceAlreadyCompleteException, JobExecutionAlreadyRunningException,
            InvalidJobParametersException, JobRestartException, InterruptedException, GendoxException {

        jobUtils.waitForJobCompletion(splitterExecution);
        boolean partial = splitterExecution.getStatus() == BatchStatus.FAILED
                && splitterExecution.getStepExecutions().stream()
                .anyMatch(step -> BatchItemProcessor.PARTIAL.equals(step.getExitStatus().getExitCode()));
        if (!partial && (splitterExecution.getStatus() != BatchStatus.COMPLETED || isDuplicate(splitterExecution))) {
            logger.info("Splitter job ended as {}, training is skipped", splitterExecution.getExitStatus().getExitCode());
            return splitterExecution;
        }
        logger.info("Splitter job finished with status: {}", splitterExecution.getStatus());

        logger.info("Starting training job...");
        JobExecution trainingExecution = trainingBatchService.runAutoTraining(projectId, timePeriod);
        jobUtils.waitForJobCompletion(trainingExecution);
        logger.info("Training job ended with status: {}", trainingExecution.getStatus());

        // A successful training run must not acknowledge uploads that failed to split.
        return partial && !isDuplicate(trainingExecution) ? splitterExecution : trainingExecution;
    }

    /** Retry uploads that arrived after a running job selected its input. */
    public BatchResult runSplitterAndTrainingForBatchOfFiles(List<QueueMessage> batch) {
        logger.info("Received {} messages from topic {}", batch.size(), documentUploadTopicName);
        List<Long> retry = new ArrayList<>();
        List<Long> failed = new ArrayList<>();
        Map<String, List<Long>> uploads = new HashMap<>();
        for (QueueMessage message : batch) {
            String projectId = getProjectId(message);
            if (projectId == null) {
                failed.add(message.getId());
            } else {
                uploads.computeIfAbsent(projectId, key -> new ArrayList<>()).add(message.getId());
            }
        }
        if (uploads.isEmpty()) {
            return new BatchResult(retry, failed);
        }

        ProjectCriteria criteria = ProjectCriteria.builder().projectIdIn(List.copyOf(uploads.keySet())).build();
        List<Project> projects;
        try {
            projects = projectService.getAllProjects(criteria, Pageable.unpaged()).getContent();
        } catch (GendoxException e) {
            throw new IllegalStateException("Could not load projects for uploaded documents", e);
        }
        for (Project project : projects) {
            if (!Boolean.TRUE.equals(project.getAutoTraining())) {
                continue;
            }
            List<Long> ids = uploads.get(project.getId().toString());
            if (ids == null) {
                continue;
            }
            try {
                JobExecution run = runSplitterAndTraining(project.getId());
                if (isDuplicate(run)) {
                    retry.addAll(ids);
                } else if (run.getStatus() != BatchStatus.STOPPED && run.getStatus() != BatchStatus.COMPLETED) {
                    failed.addAll(ids);
                }
            } catch (Exception e) {
                logger.error("Splitter and training could not run for project {}", project.getId(), e);
                failed.addAll(ids);
            }
        }
        return new BatchResult(retry, failed);
    }

    private static boolean isDuplicate(JobExecution execution) {
        return UniqueInstanceDecider.DUPLICATE_EXECUTION.equals(execution.getExitStatus().getExitCode());
    }

    private @Nullable String getProjectId(QueueMessage message) {
        try {
            return objectMapper.treeToValue(message.getPayload(), DocumentCriteria.class).getProjectId();
        } catch (JacksonException e) {
            return null;
        }
    }

}
