package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.gendoxcoreapi.model.TaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.AnswerCreationDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskAnswerBatchDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskNodeValueDTO;
import org.jspecify.annotations.Nullable;
import org.springframework.batch.core.BatchStatus;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.listener.StepExecutionListener;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.beans.factory.annotation.Value;

import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import java.util.stream.Collectors;

/** Step-scoped. A page and a question differ only in how they identify the answer to replace. */
public abstract class TaskAnswerProcessor<T> implements ItemProcessor<T, TaskAnswerBatchDTO>, StepExecutionListener {

    @Value("#{jobParameters['reGenerateExistingAnswers'] == 'true'}")
    private boolean reGenerateExistingAnswers;
    @Value("#{jobParameters['now']}")
    private Instant now;

    protected StepExecution stepExecution;
    private final AtomicInteger missing = new AtomicInteger();

    @Override
    public void beforeStep(StepExecution stepExecution) {
        this.stepExecution = stepExecution;
    }

    /** The original start time stays the same across executions of the job instance. */
    protected boolean alreadyAnswered(TaskNode answer) {
        return !reGenerateExistingAnswers || !answer.getCreatedAt().isBefore(now);
    }

    /** Keep old answers if generation failed. Only successful replacements go to the writer. */
    protected <K> @Nullable TaskAnswerBatchDTO answers(int requested, List<AnswerCreationDTO> generated,
                                                      List<TaskNode> existing, Function<TaskNodeValueDTO, K> key) {
        Set<K> replaced = generated.stream()
                .map(answer -> key.apply(answer.getNewAnswer().getNodeValue()))
                .collect(Collectors.toSet());
        missing.addAndGet(Math.max(0, requested - replaced.size()));
        if (generated.isEmpty()) {
            return null;
        }
        return new TaskAnswerBatchDTO(generated, existing.stream()
                .filter(node -> replaced.contains(key.apply(node.getNodeValue())))
                .toList());
    }

    /** Let successful chunks commit. A stop leaves unfinished work for the next execution. */
    @Override
    public @Nullable ExitStatus afterStep(StepExecution step) {
        if (step.getStatus() != BatchStatus.COMPLETED || missing.get() == 0) {
            return null;
        }
        step.setStatus(BatchStatus.FAILED);
        return ExitStatus.FAILED.addExitDescription("Answers not generated: " + missing.get());
    }
}
