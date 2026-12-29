package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.spring.batch.model.BatchJobExecution;
import dev.ctrlspace.gendox.spring.batch.repositories.BatchJobExecutionRepository;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import dev.ctrlspace.gendox.spring.batch.utils.JobUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.builder.FlowBuilder;
import org.springframework.batch.core.job.flow.Flow;
import org.springframework.batch.core.job.flow.FlowExecutionStatus;
import org.springframework.batch.core.job.flow.JobExecutionDecider;
import org.springframework.batch.core.job.flow.support.SimpleFlow;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * One run per task, or per project for jobs without a task. A run that starts while an earlier one is going ends as DUPLICATE_EXECUTION;
 * of runs started at the same moment, the earliest goes ahead.
 * <p>
 * A run whose server died does not block its project for long: {@link InterruptedJobsResumer} closes it.
 */
@Component
public class UniqueInstanceDecider implements JobExecutionDecider {

    public static final String DUPLICATE_EXECUTION = "DUPLICATE_EXECUTION";

    Logger logger = LoggerFactory.getLogger(getClass());

    private BatchJobExecutionRepository batchJobExecutionRepository;

    @Autowired
    public UniqueInstanceDecider(BatchJobExecutionRepository batchJobExecutionRepository) {
        this.batchJobExecutionRepository = batchJobExecutionRepository;
    }

    public Flow uniqueExecutionFlow(Flow flow) {
        return new FlowBuilder<SimpleFlow>("uniqueJobExecutionFlow")
                .start(this).on("CONTINUE").to(flow)
                .from(this).on(DUPLICATE_EXECUTION).end(DUPLICATE_EXECUTION)
                .end();
    }

    @Override
    public FlowExecutionStatus decide(JobExecution jobExecution, StepExecution stepExecution) {
        // only a run started before this one counts: a later one sees this run and skips itself
        boolean duplicate = findRunningInSameProject(jobExecution).stream()
                .anyMatch(other -> other.getJobExecutionId() < jobExecution.getId());
        if (duplicate) {
            logger.info("Job {} already running, skipping this execution", jobExecution.getJobInstance().getJobName());
            return new FlowExecutionStatus(DUPLICATE_EXECUTION);
        }

        return new FlowExecutionStatus("CONTINUE");
    }

    /** The runs of the same job and project that are going, also those on other servers. */
    List<BatchJobExecution> findRunningInSameProject(JobExecution jobExecution) {
        String jobName = jobExecution.getJobInstance().getJobName();
        String projectId = jobExecution.getJobParameters().getString(JobExecutionParamConstants.PROJECT_ID);
        // if projectId exists in parameters, filter by projectId
        if (projectId != null) {
            return batchJobExecutionRepository.findRunningInProject(
                    jobName, JobUtils.RUNNING_STATUSES, projectId, jobExecution.getJobParameters().getString(JobExecutionParamConstants.TASK_ID));
        }
        // if no projectId, just filter by job name and status
        return batchJobExecutionRepository.findJobExecutionByJobNameAndStatus(jobName, JobUtils.RUNNING_STATUSES);
    }
}
