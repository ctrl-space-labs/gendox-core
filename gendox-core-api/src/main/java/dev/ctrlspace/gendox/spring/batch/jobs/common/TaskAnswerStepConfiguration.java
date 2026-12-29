package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.gendoxcoreapi.services.TaskNodeService;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import org.springframework.batch.core.repository.JobRepository;
import org.springframework.batch.core.step.Step;
import org.springframework.batch.core.step.builder.StepBuilder;
import org.springframework.batch.infrastructure.repeat.RepeatStatus;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.transaction.PlatformTransactionManager;

@Configuration
public class TaskAnswerStepConfiguration {

    // A restart skips this completed step, preserving answers saved by the interrupted execution.
    @Bean
    public Step clearPreviousAnswersStep(JobRepository repository, PlatformTransactionManager transactions,
                                         TaskNodeService taskNodeService) {
        return new StepBuilder("clearPreviousAnswersStep", repository)
                .tasklet((contribution, context) -> {
                    var params = contribution.getStepExecution().getJobParameters();
                    if (Boolean.parseBoolean(params.getString(JobExecutionParamConstants.RE_GENERATE_EXISTING_ANSWERS))) {
                        taskNodeService.clearAnswersForRegeneration(TaskJobParameters.criteria(params));
                    }
                    return RepeatStatus.FINISHED;
                }, transactions)
                .build();
    }
}
