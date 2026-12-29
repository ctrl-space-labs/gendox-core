package dev.ctrlspace.gendox.spring.batch.jobs.common;

import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.TaskNodeCriteria;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import org.springframework.batch.core.job.parameters.JobParameters;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

public final class TaskJobParameters {

    private TaskJobParameters() {}

    public static TaskNodeCriteria criteria(JobParameters params) {
        return TaskNodeCriteria.builder()
                .taskId(UUID.fromString(params.getString(JobExecutionParamConstants.TASK_ID)))
                .documentNodeIds(ids(params.getString(JobExecutionParamConstants.DOCUMENT_NODE_IDS)))
                .questionNodeIds(ids(params.getString(JobExecutionParamConstants.QUESTION_NODE_IDS)))
                .pageFrom(page(params.getLong(JobExecutionParamConstants.PAGE_FROM)))
                .pageTo(page(params.getLong(JobExecutionParamConstants.PAGE_TO)))
                .build();
    }

    private static Integer page(Long number) {
        return number == null ? null : Math.toIntExact(number);
    }

    private static List<UUID> ids(String value) {
        if (value == null || value.isBlank()) {
            return List.of();
        }
        return JsonMapper.shared().readValue(value, new TypeReference<List<UUID>>() {});
    }
}
