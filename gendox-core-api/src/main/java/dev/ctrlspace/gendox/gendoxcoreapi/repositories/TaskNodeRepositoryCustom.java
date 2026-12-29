package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.TaskNodeCriteria;

import java.util.List;
import java.util.UUID;

public interface TaskNodeRepositoryCustom {

    record AnswerRef(UUID id, UUID documentId, Integer page) {}

    List<AnswerRef> findAnswersAfter(TaskNodeCriteria criteria, UUID afterId, int limit);
}
