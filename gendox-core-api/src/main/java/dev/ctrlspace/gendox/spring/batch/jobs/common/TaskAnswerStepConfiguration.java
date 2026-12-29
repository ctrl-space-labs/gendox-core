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

import java.util.UUID;

@Configuration
public class TaskAnswerStepConfiguration {

    // A restart skips this completed step, preserving answers saved by the interrupted execution.
    @Bean
    public Step clearPreviousAnswersStep(JobRepository repository, PlatformTransactionManager transactions,
                                         TaskNodeService taskNodeService) {
        return new StepBuilder("clearPreviousAnswersStep", repository)
                .tasklet((contribution, context) -> {
                    var step = contribution.getStepExecution();
                    var params = step.getJobParameters();
                    if (!Boolean.parseBoolean(params.getString(JobExecutionParamConstants.RE_GENERATE_EXISTING_ANSWERS))) {
                        return RepeatStatus.FINISHED;
                    }
                    var state = step.getExecutionContext();
                    String lastId = state.getString("lastAnswerId", "");
                    var next = taskNodeService.clearAnswersForRegeneration(TaskJobParameters.criteria(params),
                            lastId.isEmpty() ? null : UUID.fromString(lastId));
                    next.ifPresent(id -> state.putString("lastAnswerId", id.toString()));
                    return RepeatStatus.continueIf(next.isPresent());
                }, transactions)
                .build();
    }
}
