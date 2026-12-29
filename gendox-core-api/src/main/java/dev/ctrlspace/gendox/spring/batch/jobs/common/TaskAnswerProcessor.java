package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.AnswerCreationDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskAnswerBatchDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskNodeValueDTO;
import org.springframework.batch.core.step.StepExecution;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public abstract class TaskAnswerProcessor extends BatchItemProcessor {

    protected StepExecution stepExecution;

    @Override
    public void beforeStep(StepExecution stepExecution) {
        this.stepExecution = stepExecution;
    }

    private record AnswerKey(UUID questionId, Integer page) {
        static AnswerKey of(TaskNodeValueDTO value) {
            if (value.getNodeQuestionId() != null) {
                return new AnswerKey(value.getNodeQuestionId(), null);
            }
            return new AnswerKey(null, value.getOrder());
        }
    }

    protected TaskAnswerBatchDTO answers(int requested, List<AnswerCreationDTO> generated) {
        Set<AnswerKey> answered = new HashSet<>();
        for (AnswerCreationDTO answer : generated) {
            answered.add(AnswerKey.of(answer.getNewAnswer().getNodeValue()));
        }
        recordMissing(requested - answered.size());
        return generated.isEmpty() ? null : new TaskAnswerBatchDTO(generated);
    }
}
