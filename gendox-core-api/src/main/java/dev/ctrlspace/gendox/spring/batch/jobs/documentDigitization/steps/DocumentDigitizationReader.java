package dev.ctrlspace.gendox.spring.batch.jobs.documentDigitization.steps;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.TaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.TaskNodeCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.TaskDocumentMetadataDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.TaskNodeService;
import dev.ctrlspace.gendox.spring.batch.jobs.common.GendoxJpaPageReader;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.ExitStatus;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

@Component
@StepScope
public class DocumentDigitizationReader extends GendoxJpaPageReader<TaskDocumentMetadataDTO> {

    private static final Logger logger = LoggerFactory.getLogger(DocumentDigitizationReader.class);
    private final TaskNodeService taskNodeService;
    private TaskNodeCriteria criteria;

    @Value("${gendox.batch-jobs.document-digitization.job.steps.document-digitization-step.doc-page-chunk-size}")
    private int docPageChunkSize;

    @Autowired
    public DocumentDigitizationReader(TaskNodeService taskNodeService) {
        this.taskNodeService = taskNodeService;
    }


    @Override
    protected ExitStatus initializeJpaPredicate(JobParameters jobParameters) {
        String taskId = jobParameters.getString(JobExecutionParamConstants.TASK_ID);
        assert taskId != null;
        criteria = new TaskNodeCriteria();
        criteria.setTaskId(UUID.fromString(taskId));
        criteria.setNodeTypeNames(List.of("DOCUMENT"));

        ObjectMapper mapper = JsonMapper.shared();

        // Deserialize documentNodeIds list from JSON string
        String documentNodeIdsJson = jobParameters.getString(JobExecutionParamConstants.DOCUMENT_NODE_IDS);
        if (documentNodeIdsJson != null && !documentNodeIdsJson.isBlank()) {
            try {
                List<UUID>  documentNodeIds = mapper.readValue(
                        documentNodeIdsJson,
                        new TypeReference<List<UUID>>() {
                        }
                );
                criteria.setNodeIds(documentNodeIds);
            } catch (Exception e) {
                throw new RuntimeException("Failed to deserialize documentNodeIds JSON", e);
            }
        } else {
            logger.warn("No documentNodeIds provided in job parameters");
        }


        return null;
    }

    @Override
    protected Page<TaskDocumentMetadataDTO> getPageFromRepository(Pageable pageable) throws GendoxException {
        Page<TaskDocumentMetadataDTO> documentsPage = taskNodeService.getTaskDocumentMetadataByCriteria(
                criteria,
                pageable
        );

        List<UUID> ids = documentsPage.stream().filter(doc -> doc.getDocumentInstance() != null)
                .map(TaskDocumentMetadataDTO::getTaskNodeId).toList();
        if (ids.isEmpty()) {
            return new PageImpl<>(List.of(), pageable, documentsPage.getTotalElements());
        }

        // A single lookup for the reader page. Each worker receives only its own range, even if the
        // reader has moved on to the next page before processing finishes.
        var answers = taskNodeService.getExistingAnswerNodesLite(TaskNodeCriteria.builder()
                .taskId(criteria.getTaskId()).nodeTypeNames(List.of("ANSWER")).documentNodeIds(ids).build());
        var byDocument = answers.stream()
                .filter(answer -> answer.getNodeValue().getOrder() != null)
                .collect(Collectors.groupingBy(answer -> answer.getNodeValue().getNodeDocumentId(),
                        Collectors.groupingBy(answer -> answer.getNodeValue().getOrder())));

        List<TaskDocumentMetadataDTO> documentPageChunks = new ArrayList<>();
        for (TaskDocumentMetadataDTO dto : documentsPage.getContent()) {
            if (dto.getDocumentInstance() == null) {
                logger.warn("Skipping document node {}: its document no longer exists", dto.getTaskNodeId());
                continue;
            }
            Map<Integer, List<TaskNode>> byPage = byDocument.getOrDefault(dto.getTaskNodeId(), Map.of());
            Integer rawPages = dto.getDocumentInstance().getNumberOfPages();
            int totalDocumentPages = (rawPages != null && rawPages > 0) ? rawPages : 1;
            int pageStartIndex = dto.getPageFrom() == null ? 1 : Math.max(1, dto.getPageFrom());
            int pageEndIndex = dto.getPageTo() == null ? totalDocumentPages : Math.min(dto.getPageTo(), totalDocumentPages);
            for (int i = pageStartIndex; i <= pageEndIndex; i += docPageChunkSize) {
                TaskDocumentMetadataDTO chunkDto = dto.toBuilder().build();
                chunkDto.setPageFrom(i);
                int chunkEnd = Math.min(i + docPageChunkSize - 1, pageEndIndex);
                chunkDto.setPageTo(chunkEnd);
                chunkDto.setExistingAnswers(IntStream.rangeClosed(i, chunkEnd)
                        .mapToObj(page -> byPage.getOrDefault(page, List.of()))
                        .flatMap(List::stream).toList());
                documentPageChunks.add(chunkDto);
            }

        }
        return new PageImpl<>(documentPageChunks, pageable, documentsPage.getTotalElements());
    }

    @Override
    @Value("${gendox.batch-jobs.document-digitization.job.steps.document-digitization-step.pageable-size}")
    public void setPageSize(Integer pageSize) {
        super.pageSize = pageSize;
    }
}
