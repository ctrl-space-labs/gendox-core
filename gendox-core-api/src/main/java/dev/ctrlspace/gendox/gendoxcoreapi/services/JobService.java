package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Task;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.TimePeriodDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.TaskNodeCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.TaskTypeConstants;
import dev.ctrlspace.gendox.spring.batch.model.BatchJobExecution;
import dev.ctrlspace.gendox.spring.batch.model.BatchJobExecutionParams;
import dev.ctrlspace.gendox.spring.batch.model.criteria.BatchExecutionCriteria;
import dev.ctrlspace.gendox.spring.batch.model.criteria.BatchExecutionParamCriteria;
import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionParamsRepository;
import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionRepository;
import dev.ctrlspace.gendox.spring.batch.services.*;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import dev.ctrlspace.gendox.spring.batch.utils.JobUtils;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.slf4j.Logger;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.launch.JobExecutionNotRunningException;
import org.springframework.batch.core.launch.NoSuchJobExecutionException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;


@Service
public class JobService {

    Logger logger = org.slf4j.LoggerFactory.getLogger(this.getClass());

    private SplitterBatchService splitterBatchService;
    private TrainingBatchService trainingBatchService;
    private SplitterAndTrainingBatchService splitterAndTrainingBatchService;
    private DocumentInsightsBatchService documentInsightsBatchService;
    private DocumentDigitizationBatchService documentDigitizationBatchService;
    private final BatchJobExecutionRepository batchJobExecutionRepository;
    private final BatchJobExecutionParamsRepository batchJobExecutionParamsRepository;
    private final JobUtils jobUtils;

    @Autowired
    public JobService(SplitterBatchService splitterBatchService,
                      TrainingBatchService trainingBatchService,
                      SplitterAndTrainingBatchService splitterAndTrainingBatchService,
                      DocumentInsightsBatchService documentInsightsBatchService,
                      DocumentDigitizationBatchService documentDigitizationBatchService,
                      BatchJobExecutionRepository batchJobExecutionRepository,
                      BatchJobExecutionParamsRepository batchJobExecutionParamsRepository,
                      JobUtils jobUtils) {
        this.splitterBatchService = splitterBatchService;
        this.trainingBatchService = trainingBatchService;
        this.splitterAndTrainingBatchService = splitterAndTrainingBatchService;
        this.documentInsightsBatchService = documentInsightsBatchService;
        this.documentDigitizationBatchService = documentDigitizationBatchService;
        this.batchJobExecutionRepository = batchJobExecutionRepository;
        this.batchJobExecutionParamsRepository = batchJobExecutionParamsRepository;
        this.jobUtils = jobUtils;
    }

    /** The latest job executions of a task, newest first. */
    public List<BatchJobExecution> getLatestTaskJobs(UUID projectId, UUID taskId, int count) {
        return getTaskJobs(projectId, taskId, count, false);
    }

    private List<BatchJobExecution> getTaskJobs(UUID projectId, UUID taskId, int count, boolean activeOnly) {
        BatchExecutionCriteria criteria = BatchExecutionCriteria.builder()
                .activeOnly(activeOnly)
                .matchAllParams(List.of(
                        BatchExecutionParamCriteria.builder()
                                .paramName(JobExecutionParamConstants.TASK_ID)
                                .paramValue(taskId.toString())
                                .build(),
                        BatchExecutionParamCriteria.builder()
                                .paramName(JobExecutionParamConstants.PROJECT_ID)
                                .paramValue(projectId.toString())
                                .build()))
                .build();
        return jobUtils.getJobsByCriteria(criteria,
                PageRequest.of(0, count, Sort.by(Sort.Direction.DESC, "jobExecutionId"))).getContent();
    }

    /** A task remains active while waiting for a replacement execution. */
    public boolean isTaskRunning(UUID projectId, UUID taskId) {
        return !getTaskJobs(projectId, taskId, 1, true).isEmpty();
    }

    /**
     * Ensures the job execution exists and its {@link JobExecutionParamConstants#PROJECT_ID} parameter matches the given project.
     */
    public void assertJobExecutionBelongsToProject(Long jobExecutionId, UUID expectedProjectId) throws GendoxException {
        if (!batchJobExecutionRepository.existsById(jobExecutionId)) {
            throw new GendoxException("JOB_EXECUTION_NOT_FOUND",
                    "Job execution not found: " + jobExecutionId, HttpStatus.NOT_FOUND);
        }
        BatchJobExecutionParams projectParam = batchJobExecutionParamsRepository
                .findByExecutionIdAndName(jobExecutionId, JobExecutionParamConstants.PROJECT_ID);
        String paramValue = projectParam != null ? projectParam.getParameterValue() : null;
        if (paramValue == null || !expectedProjectId.toString().equals(paramValue)) {
            throw new GendoxException("JOB_PROJECT_MISMATCH",
                    "Job execution does not belong to the specified project", HttpStatus.BAD_REQUEST);
        }
    }

    /**
     * Asks a run to stop, on whichever server it is: chunk-based jobs stop after the current chunk, deep thinking at its
     * next cancellation check. JobOperator.stop() is not used because it marks the run ended (STOPPED) at once, while
     * its current chunk is still working, and then nobody sees the request.
     */
    public void stopJob(Long jobExecutionId) throws NoSuchJobExecutionException, JobExecutionNotRunningException {
        if (batchJobExecutionRepository.requestStop(jobExecutionId, false) == 0) {
            if (!batchJobExecutionRepository.existsById(jobExecutionId)) {
                throw new NoSuchJobExecutionException("No job execution with id " + jobExecutionId);
            }
            throw new JobExecutionNotRunningException("Job execution " + jobExecutionId + " is not running");
        }
    }

    /**
     * Reads the latest DB status in a separate transaction so long-running callers
     * (e.g. tasklets) do not observe stale persistence-context state.
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW, readOnly = true, isolation = Isolation.READ_COMMITTED)
    public boolean isDeepThinkingCancellationRequested(Long jobExecutionId, boolean fallbackTerminateOnly) {
        if (jobExecutionId == null) {
            return fallbackTerminateOnly;
        }

        boolean dbStopping = batchJobExecutionRepository.findById(jobExecutionId)
                .map(jobExecution -> BatchStatus.STOPPING.name().equalsIgnoreCase(jobExecution.getStatus()))
                .orElse(false);

        return fallbackTerminateOnly || dbStopping;
    }

    @Async
    public void executeSplitter(UUID projectId, TimePeriodDTO timePeriod) throws GendoxException {
        logger.info("Process Splitter started for Project ID = {}", projectId);
        try {
            JobExecution splitterJobExecution = splitterBatchService.runAutoSplitter(projectId, timePeriod);
            logger.info("Splitter Job Execution Status: {}", splitterJobExecution.getStatus());
        } catch (Exception e) {
            throw new GendoxException("SPLITTER_JOB_FAILED", "Error during splitter job execution: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
        logger.info("Process Splitter finished");
    }

    @Async
    public void executeTraining(UUID projectId, TimePeriodDTO timePeriod) throws GendoxException {
        logger.info("Process Training started for Project ID = {}", projectId);
        try {
            JobExecution trainingJobExecution = trainingBatchService.runAutoTraining(projectId, timePeriod);
            logger.info("Training Job Execution Status: {}", trainingJobExecution.getStatus());
        } catch (Exception e) {
            throw new GendoxException("TRAINING_JOB_FAILED", "Error during training job execution: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
        logger.info("Process Training finished");
    }

    @Async
    public void executeSplitterAndTraining(UUID projectId, TimePeriodDTO timePeriod) throws GendoxException {
        logger.info("Process Splitter and Training started for Project ID = {}", projectId);
        try {
            JobExecution jobExecution = splitterAndTrainingBatchService.runSplitterAndTraining(projectId, timePeriod);
            logger.info("Splitter and Training Job Execution Status: {}", jobExecution.getStatus());
        } catch (Exception e) {
            throw new GendoxException("SPLITTER_AND_TRAINING_JOB_FAILED", "Error during splitter and training job execution: " + e.getMessage(), HttpStatus.INTERNAL_SERVER_ERROR);
        }
        logger.info("Process Splitter and Training finished");
    }

    @Async
    public CompletableFuture<JobExecution> executeDocumentInsightsTask(Task task, TaskNodeCriteria criteria) {
        try {
            logger.info("Starting Document Insights async batch for task {}", task.getId());
            JobExecution jobExecution = documentInsightsBatchService.runDocumentInsights(task, criteria);
            logger.info("Document Insights Job Execution Status: {}", jobExecution.getStatus());
            return CompletableFuture.completedFuture(jobExecution);
        } catch (Exception e) {
            logger.error("Error executing Document Insights task {}", task.getId(), e);
            return CompletableFuture.completedFuture(null);
        }
    }

    @Async
    public CompletableFuture<JobExecution> executeDocumentDigitizationTask(Task task, TaskNodeCriteria criteria) {
        try {
            logger.info("Starting Document Digitization async batch for task {}", task.getId());
            JobExecution jobExecution = documentDigitizationBatchService.runDocumentDigitization(task, criteria);
            logger.info("Document Digitization Job Execution Status: {}", jobExecution.getStatus());
            return CompletableFuture.completedFuture(jobExecution);
        } catch (Exception e) {
            logger.error("Error executing Document Insights task {}", task.getId(), e);
            return CompletableFuture.completedFuture(null);
        }
    }


}
