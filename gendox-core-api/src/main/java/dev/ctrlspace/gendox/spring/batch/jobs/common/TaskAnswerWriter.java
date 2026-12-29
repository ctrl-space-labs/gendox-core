package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.AnswerCreationDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskAnswerBatchDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TaskEdgeService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TaskNodeService;
import org.springframework.batch.infrastructure.item.Chunk;
import org.springframework.batch.infrastructure.item.ItemWriter;
import org.springframework.stereotype.Component;

import java.util.List;

@Component
public class TaskAnswerWriter implements ItemWriter<TaskAnswerBatchDTO> {

    private final TaskEdgeService taskEdgeService;
    private final TaskNodeService taskNodeService;

    public TaskAnswerWriter(TaskEdgeService taskEdgeService, TaskNodeService taskNodeService) {
        this.taskEdgeService = taskEdgeService;
        this.taskNodeService = taskNodeService;
    }

    @Override
    public void write(Chunk<? extends TaskAnswerBatchDTO> chunk) throws GendoxException {
        List<AnswerCreationDTO> answers = chunk.getItems().stream()
                .flatMap(batch -> batch.getNewAnswers().stream())
                .toList();
        taskEdgeService.createAnswerNodesAndEdges(answers);

        // Filling a gap also changes the answers a document summary is based on.
        answers.stream()
                .map(AnswerCreationDTO::getDocumentNode)
                .distinct()
                .forEach(taskNodeService::clearInsightSummary);
    }
}
