package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.gendoxcoreapi.model.TaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.AnswerCreationDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskAnswerBatchDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskNodeValueDTO;
import org.springframework.batch.core.step.StepExecution;
import org.springframework.beans.factory.annotation.Value;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public abstract class TaskAnswerProcessor extends BatchItemProcessor {

    @Value("#{jobParameters['reGenerateExistingAnswers'] == 'true'}")
    private boolean reGenerateExistingAnswers;
    @Value("#{jobParameters['now']}")
    private Instant now;

    protected StepExecution stepExecution;

    @Override
    public void beforeStep(StepExecution stepExecution) {
        this.stepExecution = stepExecution;
    }

    protected boolean alreadyAnswered(TaskNode answer) {
        if (!reGenerateExistingAnswers) {
            return true;
        }
        // A restart keeps the original job start time. Keep replacements already committed by this run.
        return !answer.getCreatedAt().isBefore(now);
    }

    private record AnswerKey(UUID questionId, Integer page) {
        static AnswerKey of(TaskNodeValueDTO value) {
            if (value.getNodeQuestionId() != null) {
                return new AnswerKey(value.getNodeQuestionId(), null);
            }
            return new AnswerKey(null, value.getOrder());
        }
    }

    protected TaskAnswerBatchDTO answers(int requested, List<AnswerCreationDTO> generated, List<TaskNode> existing) {
        Set<AnswerKey> replacements = new HashSet<>();
        for (AnswerCreationDTO answer : generated) {
            replacements.add(AnswerKey.of(answer.getNewAnswer().getNodeValue()));
        }
        recordMissing(requested - replacements.size());
        if (generated.isEmpty()) {
            return null;
        }

        // Delete a previous answer only when the writer can save its replacement in the same transaction.
        List<TaskNode> toDelete = existing.stream()
                .filter(answer -> replacements.contains(AnswerKey.of(answer.getNodeValue())))
                .toList();
        return new TaskAnswerBatchDTO(generated, toDelete);
    }
}
