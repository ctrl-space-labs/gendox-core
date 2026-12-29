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

/** For the same project and task, the lower execution ID wins a simultaneous start. */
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
        boolean duplicate = findRunningInSameProject(jobExecution).stream()
                .anyMatch(other -> other.getJobExecutionId() < jobExecution.getId());
        if (duplicate) {
            logger.info("Job {} already running, skipping this execution", jobExecution.getJobInstance().getJobName());
            return new FlowExecutionStatus(DUPLICATE_EXECUTION);
        }

        return new FlowExecutionStatus("CONTINUE");
    }

    /** Query shared metadata so running jobs on other instances also count. */
    List<BatchJobExecution> findRunningInSameProject(JobExecution jobExecution) {
        String jobName = jobExecution.getJobInstance().getJobName();
        String projectId = jobExecution.getJobParameters().getString(JobExecutionParamConstants.PROJECT_ID);
        if (projectId != null) {
            return batchJobExecutionRepository.findRunningInProject(
                    jobName, JobUtils.RUNNING_STATUSES, projectId, jobExecution.getJobParameters().getString(JobExecutionParamConstants.TASK_ID));
        }
        return batchJobExecutionRepository.findJobExecutionByJobNameAndStatus(jobName, JobUtils.RUNNING_STATUSES);
    }
}
