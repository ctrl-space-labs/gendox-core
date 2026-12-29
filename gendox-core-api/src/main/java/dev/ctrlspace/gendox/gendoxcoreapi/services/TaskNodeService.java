package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.DocumentInstance;
import dev.ctrlspace.gendox.gendoxcoreapi.model.TaskEdge;
import com.querydsl.core.types.Expression;
import com.querydsl.core.types.Order;
import com.querydsl.core.types.OrderSpecifier;
import dev.ctrlspace.gendox.gendoxcoreapi.model.QTaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.TaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Task;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.DocumentCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.TaskNodeCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.*;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TaskEdgeRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TaskNodeRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TaskNodeRepositoryCustom.AnswerRef;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.TaskNodePredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.TaskNodeTypeConstants;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.TaskTypeConstants;
import jakarta.persistence.EntityManager;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.querydsl.QPageRequest;
import org.springframework.data.querydsl.QSort;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.util.*;
import java.util.stream.Collectors;

@Service
public class TaskNodeService {
    Logger logger = LoggerFactory.getLogger(TaskNodeService.class);

    private final TaskNodeRepository taskNodeRepository;
    private final TaskEdgeRepository taskEdgeRepository;
    private final TypeService typeService;
    private final EntityManager entityManager;
    private final DocumentService documentService;
    private final SecurityUtils securityUtils;


    @Autowired
    public TaskNodeService(TaskNodeRepository taskNodeRepository,
                           TaskEdgeRepository taskEdgeRepository,
                           TypeService typeService,
                           EntityManager entityManager,
                           @Lazy DocumentService documentService,
                           SecurityUtils securityUtils) {
        this.taskNodeRepository = taskNodeRepository;
        this.taskEdgeRepository = taskEdgeRepository;
        this.typeService = typeService;
        this.entityManager = entityManager;
        this.documentService = documentService;
        this.securityUtils = securityUtils;
    }


    public TaskNode createTaskNode(TaskNode taskNode) throws GendoxException {
        logger.info("Creating new task node: {}", taskNode);
        if (taskNode.getNodeType().equals(typeService.getTaskNodeTypeByName(TaskNodeTypeConstants.QUESTION))) {
            prepareQuestionInsightConfigForSave(taskNode.getNodeValue());
            Integer maxOrder = findMaxOrderByTaskId(taskNode.getTaskId());
            int nextOrder = (maxOrder != null ? maxOrder : 0) + 1;
            taskNode.getNodeValue().setOrder(nextOrder);
        }
        return taskNodeRepository.saveAndFlush(taskNode);
    }

    @Transactional
    public List<TaskNode> createTaskNodesBatch(List<TaskNode> taskNodes) throws GendoxException {
        if (taskNodes == null || taskNodes.isEmpty()) return Collections.emptyList();

        // All nodes must belong to the same task
        UUID taskId = taskNodes.get(0).getTaskId();
        // Find the current max order ONCE
        Integer maxOrder = findMaxOrderByTaskId(taskId);
        int nextOrder = (maxOrder != null ? maxOrder : 0) + 1;

        for (TaskNode node : taskNodes) {
            if (node.getNodeType().equals(typeService.getTaskNodeTypeByName(TaskNodeTypeConstants.QUESTION))) {
                prepareQuestionInsightConfigForSave(node.getNodeValue());
                node.getNodeValue().setOrder(nextOrder++);
            }
        }
        return taskNodeRepository.saveAll(taskNodes);
    }

    public TaskNode updateTaskNode(TaskNodeDTO taskNodeDTO, Task task) throws GendoxException {
        TaskNode existing = taskNodeRepository.findById(taskNodeDTO.getId())
                .orElseThrow(() -> new GendoxException("TASK_NODE_NOT_FOUND", "Node not found", HttpStatus.NOT_FOUND));
        logger.trace("Updating task node: {} with data: {}", existing.getId(), taskNodeDTO);
        if (!existing.getTaskId().equals(task.getId())) {
            throw new GendoxException("TASK_NODE_NOT_IN_TASK", "Task node does not belong to the specified task", HttpStatus.FORBIDDEN);
        }

        // check for Answer nodes to delete if document insights task questions or documents changed
        if (TaskTypeConstants.DOCUMENT_INSIGHTS.equalsIgnoreCase(task.getTaskType().getName())) {
            deleteRelatedAnswerNodes(existing, taskNodeDTO);
        }

        // ---- LEVEL 1: Primitive attributes -----
        if (taskNodeDTO.getParentNodeId() != null) {
            existing.setParentNodeId(taskNodeDTO.getParentNodeId());
        }
        if (taskNodeDTO.getDocumentId() != null) {
            existing.setDocumentId(taskNodeDTO.getDocumentId());
        }
        if (taskNodeDTO.getNodeType() != null) {
            existing.setNodeType(typeService.getTaskNodeTypeByName(taskNodeDTO.getNodeType()));
        }
        if (taskNodeDTO.getUserId() != null) {
            existing.setUpdatedBy(taskNodeDTO.getUserId());
        }

        // ---- LEVEL 2: NodeValue (nested DTO) -----
        if (taskNodeDTO.getNodeValue() != null) {
            if (existing.getNodeValue() == null) {
                existing.setNodeValue(new TaskNodeValueDTO());
            }

            TaskNodeValueDTO incomingValue = taskNodeDTO.getNodeValue();
            TaskNodeValueDTO currentValue = existing.getNodeValue();

            if (incomingValue.getMessage() != null) {
                currentValue.setMessage(incomingValue.getMessage());
            }
            if (incomingValue.getAnswerValue() != null) currentValue.setAnswerValue(incomingValue.getAnswerValue());
            if (incomingValue.getAnswerFlagEnum() != null)
                currentValue.setAnswerFlagEnum(incomingValue.getAnswerFlagEnum());
            if (incomingValue.getQuestionTitle() != null)
                currentValue.setQuestionTitle(incomingValue.getQuestionTitle());
            if (incomingValue.getOrder() != null) currentValue.setOrder(incomingValue.getOrder());
            if (incomingValue.getInsightConfig() != null) {
                prepareQuestionInsightConfigForSave(incomingValue);
                currentValue.setInsightConfig(incomingValue.getInsightConfig());
            }
            if (incomingValue.getDecisionResult() != null) {
                currentValue.setDecisionResult(incomingValue.getDecisionResult());
            }


            // ---- LEVEL 3: Metadata -----
            if (incomingValue.getDocumentMetadata() != null) {

                if (currentValue.getDocumentMetadata() == null) {
                    currentValue.setDocumentMetadata(new TaskDocumentMetadataDTO());
                }

                TaskDocumentMetadataDTO incMeta = incomingValue.getDocumentMetadata();
                TaskDocumentMetadataDTO curMeta = currentValue.getDocumentMetadata();

                if (incMeta.getPrompt() != null) {
                    curMeta.setPrompt(incMeta.getPrompt());
                }
                if (incMeta.getStructure() != null) {
                    curMeta.setStructure(incMeta.getStructure());
                }
                if (incMeta.getSupportingDocumentIds() != null) {
                    curMeta.setSupportingDocumentIds(incMeta.getSupportingDocumentIds());
                }
                if (incMeta.getInsightsSummary() != null) {
                    curMeta.setInsightsSummary(incMeta.getInsightsSummary());
                }

                // allPages / page range
                Boolean allPages = incMeta.getAllPages();
                Integer from = incMeta.getPageFrom();
                Integer to = incMeta.getPageTo();

                if (Boolean.TRUE.equals(allPages)) {
                    curMeta.setAllPages(true);
                    curMeta.setPageFrom(null);
                    curMeta.setPageTo(null);
                } else {
                    boolean hasRangeUpdate = (from != null) || (to != null);

                    if (from != null) {
                        curMeta.setPageFrom(from);
                    }
                    if (to != null) {
                        curMeta.setPageTo(to);
                    }

                    if (allPages != null) {
                        curMeta.setAllPages(allPages);
                    } else if (hasRangeUpdate) {
                        curMeta.setAllPages(false);
                    }

                }
            }
        }

        return taskNodeRepository.save(existing);
    }


    /**
     * Validates that every document referenced by the nodes (the node's documentId and any
     * supportingDocumentIds) can be used by a task of the given project. Runs a single query.
     */
    public void validateNodeDocumentsAccessible(Collection<TaskNodeDTO> taskNodeDTOs, UUID projectId) throws GendoxException {
        List<UUID> documentIds = new ArrayList<>();
        for (TaskNodeDTO dto : taskNodeDTOs) {
            documentIds.add(dto.getDocumentId());
            if (dto.getNodeValue() != null && dto.getNodeValue().getDocumentMetadata() != null
                    && dto.getNodeValue().getDocumentMetadata().getSupportingDocumentIds() != null) {
                documentIds.addAll(dto.getNodeValue().getDocumentMetadata().getSupportingDocumentIds());
            }
        }
        documentIds.removeIf(Objects::isNull);
        if (documentIds.isEmpty()) {
            return;
        }
        if (!securityUtils.areAllDocumentsInAnyProject(documentIds, List.of(projectId))) {
            throw new GendoxException("DOCUMENT_NOT_IN_PROJECT", "One or more documents do not belong to the project", HttpStatus.FORBIDDEN);
        }
    }

    public TaskNode updateTaskNodesMetadata(TaskDocumentMetadataDTO taskDocumentMetadataDTO) throws GendoxException {
        logger.debug("Updating task node for document digitization: {}", taskDocumentMetadataDTO);

        TaskNode existing = taskNodeRepository.findById(taskDocumentMetadataDTO.getTaskNodeId())
                .orElseThrow(() -> new GendoxException("TASK_NODE_NOT_FOUND", "TaskNode not found for update", HttpStatus.NOT_FOUND));

        if (existing.getNodeValue() == null) {
            existing.setNodeValue(new TaskNodeValueDTO());
        }
        if (existing.getNodeValue().getDocumentMetadata() == null) {
            existing.getNodeValue().setDocumentMetadata(new TaskDocumentMetadataDTO());
        }

        if (taskDocumentMetadataDTO.getPrompt() != null) {
            existing.getNodeValue().getDocumentMetadata().setPrompt(taskDocumentMetadataDTO.getPrompt());
        }
        if (taskDocumentMetadataDTO.getStructure() != null) {
            existing.getNodeValue().getDocumentMetadata().setStructure(taskDocumentMetadataDTO.getStructure());
        }
        if (taskDocumentMetadataDTO.getSupportingDocumentIds() != null) {
            existing.getNodeValue().getDocumentMetadata().setSupportingDocumentIds(taskDocumentMetadataDTO.getSupportingDocumentIds());
        }
        if (taskDocumentMetadataDTO.getInsightsSummary() != null) {
            existing.getNodeValue().getDocumentMetadata().setInsightsSummary(taskDocumentMetadataDTO.getInsightsSummary());
        }

        // allPages / page range
        Boolean allPages = taskDocumentMetadataDTO.getAllPages();
        Integer from = taskDocumentMetadataDTO.getPageFrom();
        Integer to = taskDocumentMetadataDTO.getPageTo();

        if (Boolean.TRUE.equals(allPages)) {
            existing.getNodeValue().getDocumentMetadata().setAllPages(true);
            existing.getNodeValue().getDocumentMetadata().setPageFrom(null);
            existing.getNodeValue().getDocumentMetadata().setPageTo(null);
        } else {
            boolean hasRangeUpdate = (from != null) || (to != null);

            if (from != null) {
                existing.getNodeValue().getDocumentMetadata().setPageFrom(from);
            }
            if (to != null) {
                existing.getNodeValue().getDocumentMetadata().setPageTo(to);
            }

            if (allPages != null) {
                existing.getNodeValue().getDocumentMetadata().setAllPages(allPages);
            } else if (hasRangeUpdate) {
                existing.getNodeValue().getDocumentMetadata().setAllPages(false);
            }
        }

        return taskNodeRepository.save(existing);
    }

    public TaskNode getTaskNodeById(UUID taskNodeId) {
        logger.trace("Fetching task node by ID: {}", taskNodeId);
        return taskNodeRepository.findById(taskNodeId)
                .orElseThrow(() -> new RuntimeException("Task node not found"));
    }

    public Page<TaskNode> getTaskNodesByTaskId(UUID taskId, Pageable pageable) {
        logger.trace("Fetching task nodes for task: {}", taskId);
        return taskNodeRepository.findAllByTaskId(taskId, pageable);
    }

    public Page<TaskNode> getTaskNodesByCriteria(TaskNodeCriteria criteria, Pageable pageable) {
        logger.trace("Fetching task nodes by criteria: {}", criteria);
        Page<TaskNode> page = taskNodeRepository.findAll(TaskNodePredicates.build(criteria), withSubquerySort(criteria, pageable));
        // Return the requested pageable: a subquery QSort holds QueryDSL expressions that can't be serialized
        return new PageImpl<>(page.getContent(), pageable, page.getTotalElements());
    }

    /**
     * "title" and "answer" aren't TaskNode properties, so sort=title / sort=answer are turned into
     * subquery sorts: the document title, or the answer value to criteria.sortQuestionNodeId.
     */
    private Pageable withSubquerySort(TaskNodeCriteria criteria, Pageable pageable) {
        Sort.Order title = pageable.getSort().getOrderFor("title");
        Sort.Order answer = pageable.getSort().getOrderFor("answer");
        Sort.Order order = title != null ? title : answer;
        if (order == null || (answer != null && criteria.getSortQuestionNodeId() == null)) {
            return pageable;
        }

        Expression<String> sortBy = title != null
                ? TaskNodePredicates.documentTitle()
                : TaskNodePredicates.answerValue(criteria.getSortQuestionNodeId());
        QSort sort = new QSort(
                new OrderSpecifier<>(order.isAscending() ? Order.ASC : Order.DESC, sortBy, OrderSpecifier.NullHandling.NullsLast),
                QTaskNode.taskNode.id.asc()); // ties (e.g. many "No" answers) need a stable order to page through
        return QPageRequest.of(pageable.getPageNumber(), pageable.getPageSize(), sort);
    }

    private static final int ANSWER_BATCH_SIZE = 1000;

    public Set<UUID> getAnsweredQuestionIds(UUID taskId, UUID documentNodeId) {
        Long answerType = typeService.getTaskNodeTypeByName(TaskNodeTypeConstants.ANSWER).getId();
        return taskNodeRepository.findAnsweredQuestionIds(taskId, answerType, documentNodeId.toString());
    }

    public Map<UUID, Set<Integer>> getDigitizedPages(UUID taskId, List<UUID> documentNodeIds) {
        if (documentNodeIds.isEmpty()) {
            return Map.of();
        }
        var criteria = TaskNodeCriteria.builder().taskId(taskId).documentNodeIds(documentNodeIds)
                .nodeTypeNames(List.of(TaskNodeTypeConstants.ANSWER)).build();
        Map<UUID, Set<Integer>> pages = new HashMap<>();
        UUID after = null;
        while (true) {
            var answers = taskNodeRepository.findAnswersAfter(criteria, after, ANSWER_BATCH_SIZE);
            for (AnswerRef answer : answers) {
                if (answer.page() != null) {
                    pages.computeIfAbsent(answer.documentId(), id -> new HashSet<>()).add(answer.page());
                }
            }
            if (answers.size() < ANSWER_BATCH_SIZE) {
                return pages;
            }
            after = answers.getLast().id();
        }
    }

    public Page<DocumentNodeAnswerPagesDTO> getDocumentNodeAnswerPages(UUID taskId, Pageable pageable) {
        Type documentNodeType = typeService.getTaskNodeTypeByName(TaskNodeTypeConstants.DOCUMENT);
        Type answerNodeType = typeService.getTaskNodeTypeByName(TaskNodeTypeConstants.ANSWER);

        List<Object[]> rawRows = taskNodeRepository.findDocumentNodeAnswerPagesByTaskId(
                taskId,
                documentNodeType.getId(),
                answerNodeType.getId()
        );

        List<DocumentNodeAnswerPagesDTO> results = rawRows.stream().map(row ->
                DocumentNodeAnswerPagesDTO.builder()
                        .taskDocumentNodeId((UUID) row[0])
                        .documentPages(row[1] == null ? null : ((Number) row[1]).intValue())
                        .numberOfNodePages(row[2] == null ? 0 : ((Number) row[2]).intValue())
                        .maxNodePage(row[3] == null ? 0 : ((Number) row[3]).intValue())
                        .build()
        ).toList();

        // Pagination manually
        int total = results.size();
        int start = (int) pageable.getOffset();
        int end = Math.min(start + pageable.getPageSize(), total);
        List<DocumentNodeAnswerPagesDTO> pageList = start < end ? results.subList(start, end) : Collections.emptyList();

        return new PageImpl<>(pageList, pageable, total);
    }

    public Page<TaskNode> findAnswerNodesBatch(UUID taskId,
                                               List<UUID> documentNodeIds,
                                               List<UUID> questionNodeIds,
                                               Pageable pageable) {
        return taskNodeRepository
                .findAnswerNodesByDocumentIdsAndQuestionIds(taskId, documentNodeIds, questionNodeIds, pageable);
    }


    public Page<TaskNode> getTaskNodesByType(UUID taskId, String nodeTypeName) {
        TaskNodeCriteria criteria = new TaskNodeCriteria();
        criteria.setTaskId(taskId);
        criteria.setNodeTypeNames(Collections.singletonList(nodeTypeName));
        return getTaskNodesByCriteria(criteria, Pageable.unpaged());
    }

    public void deleteTaskNodesByIds(List<UUID> taskNodeIds) {
        if (taskNodeIds == null || taskNodeIds.isEmpty()) {
            return;
        }
        taskNodeRepository.deleteAllByIds(taskNodeIds);
    }

    @Transactional
    public void clearInsightSummary(TaskNode document) {
        TaskDocumentMetadataDTO metadata = document.getNodeValue().getDocumentMetadata();
        if (metadata != null && metadata.getInsightsSummary() != null) {
            // The reader may have loaded this document in an earlier chunk.
            TaskNode current = getTaskNodeById(document.getId());
            TaskDocumentMetadataDTO currentMetadata = current.getNodeValue().getDocumentMetadata();
            if (currentMetadata != null) {
                currentMetadata.setInsightsSummary(null);
            }
        }
    }

    /** Returns the last scanned ID when the cleanup step needs another transaction. */
    @Transactional
    public Optional<UUID> clearAnswersForRegeneration(TaskNodeCriteria selection, UUID afterId) {
        var criteria = selection.toBuilder().nodeTypeNames(List.of(TaskNodeTypeConstants.ANSWER)).build();
        var answers = taskNodeRepository.findAnswersAfter(criteria, afterId, ANSWER_BATCH_SIZE);
        if (answers.isEmpty()) {
            return Optional.empty();
        }

        // Most documents have neither a page restriction nor a summary to invalidate.
        var documentIds = answers.stream().map(AnswerRef::documentId).collect(Collectors.toSet());
        Long documentType = typeService.getTaskNodeTypeByName(TaskNodeTypeConstants.DOCUMENT).getId();
        Map<UUID, TaskDocumentMetadataDTO> ranges = new HashMap<>();
        for (TaskNode doc : taskNodeRepository.findDocumentsWithPageRangeOrSummary(
                selection.getTaskId(), documentType, documentIds)) {
            var metadata = doc.getNodeValue().getDocumentMetadata();
            metadata.setInsightsSummary(null);
            ranges.put(doc.getId(), metadata);
        }
        List<UUID> ids = new ArrayList<>();
        for (AnswerRef answer : answers) {
            var range = ranges.get(answer.documentId());
            if (answer.page() == null || range == null || range.includesPage(answer.page())) {
                ids.add(answer.id());
            }
        }
        if (!ids.isEmpty()) {
            taskEdgeRepository.deleteConnectedTo(ids);
            taskNodeRepository.deleteAllByIds(ids);
        }
        return answers.size() == ANSWER_BATCH_SIZE ? Optional.of(answers.getLast().id()) : Optional.empty();
    }

    private TaskNodeCriteria documentCriteria(TaskNodeCriteria selection) {
        return TaskNodeCriteria.builder()
                .taskId(selection.getTaskId())
                .nodeTypeNames(List.of(TaskNodeTypeConstants.DOCUMENT))
                .nodeIds(selection.getDocumentNodeIds())
                .build();
    }

    public void deleteAnswerTaskNodes(Page<TaskNode> taskNodes) {
        List<UUID> nodeIdsToDelete = taskNodes.stream()
                .map(TaskNode::getId)
                .toList();
        deleteAnswersConnectionEdges(nodeIdsToDelete);
        deleteTaskNodesByIds(nodeIdsToDelete);
    }

    /**
     * Delete generated ANSWER nodes of a task, cleaning up their connecting edges first
     * so the foreign keys on {@code task_edges} are not violated.
     *
     * @param taskId          the task whose answers to delete
     * @param documentNodeIds when non-empty, only answers linked to these DOCUMENT nodes
     *                        are removed
     * @param answerNodeIds   when non-empty, only these specific ANSWER nodes are removed
     *                        (e.g. individual pages). Combined with {@code documentNodeIds}
     *                        as an intersection. When both are null/empty, every ANSWER node
     *                        of the task is removed.
     * @return the number of ANSWER nodes deleted
     */
    @Transactional
    public int deleteAnswerNodes(UUID taskId, List<UUID> documentNodeIds, List<UUID> answerNodeIds) {
        TaskNodeCriteria.TaskNodeCriteriaBuilder criteriaBuilder = TaskNodeCriteria.builder()
                .taskId(taskId)
                .nodeTypeNames(List.of(TaskNodeTypeConstants.ANSWER));
        if (documentNodeIds != null && !documentNodeIds.isEmpty()) {
            criteriaBuilder.documentNodeIds(documentNodeIds);
        }
        if (answerNodeIds != null && !answerNodeIds.isEmpty()) {
            criteriaBuilder.nodeIds(answerNodeIds);
        }

        Page<TaskNode> answerNodes = getTaskNodesByCriteria(criteriaBuilder.build(), Pageable.unpaged());

        // Safety guard: never delete anything that is not an ANSWER node.
        List<TaskNode> onlyAnswers = answerNodes.getContent().stream()
                .filter(node -> TaskNodeTypeConstants.ANSWER.equals(node.getNodeType().getName()))
                .toList();
        if (onlyAnswers.size() != answerNodes.getNumberOfElements()) {
            logger.warn("SAFETY GUARD: filtered {} non-ANSWER node(s) out of answer deletion for task {}",
                    answerNodes.getNumberOfElements() - onlyAnswers.size(), taskId);
        }
        if (onlyAnswers.isEmpty()) {
            logger.info("No answer nodes to delete for task {} (documentNodeIds={}, answerNodeIds={})",
                    taskId, documentNodeIds, answerNodeIds);
            return 0;
        }

        List<UUID> idsToDelete = onlyAnswers.stream().map(TaskNode::getId).toList();
        deleteAnswersConnectionEdges(idsToDelete);
        deleteTaskNodesByIds(idsToDelete);
        logger.info("Deleted {} answer node(s) for task {} (documentNodeIds={}, answerNodeIds={})",
                idsToDelete.size(), taskId, documentNodeIds, answerNodeIds);
        return idsToDelete.size();
    }

    public void deleteDocumentNodeAndConnectionNodesByDocumentId(UUID documentId) throws GendoxException {
        logger.info("Deleting document node and its connection nodes for document: {}", documentId);

        // Fetch all task nodes that are of type DOCUMENT and have the given documentId
        List<TaskNode> documentNodes = taskNodeRepository.findAllByDocumentIdAndNodeTypeName(documentId, TaskNodeTypeConstants.DOCUMENT);
        if (documentNodes == null || documentNodes.isEmpty()) {
            return;
        }

        for (TaskNode documentNode : documentNodes) {
            // Delete the document node and its connected edges
            deleteTaskNodeAndConnectionNodes(documentNode.getId());
        }
    }

    @Transactional
    public void deleteTaskNodeAndConnectionNodes(UUID taskNodeId) {
        logger.info("Deleting task node and its connection nodes: {}", taskNodeId);

        // Find all edges connected to this node
        List<TaskEdge> edgesToDeleteTo = taskEdgeRepository.findAllByToNodeIdIn(List.of(taskNodeId));

        List<UUID> fromNodeIds = edgesToDeleteTo.stream()
                .map(edge -> edge.getFromNode().getId())
                .toList();

        List<UUID> edgeIDsToDeleteFrom = taskEdgeRepository.findAllIdsByFromNodeIdIn(fromNodeIds);

        Set<UUID> allEdgeIdsToDelete = new HashSet<>();
        allEdgeIdsToDelete.addAll(edgesToDeleteTo.stream().map(TaskEdge::getId).toList());
        allEdgeIdsToDelete.addAll(edgeIDsToDeleteFrom);

        if (!allEdgeIdsToDelete.isEmpty()) {
            taskEdgeRepository.deleteAllByIds(new ArrayList<>(allEdgeIdsToDelete));
            entityManager.clear();
        }

        if (!fromNodeIds.isEmpty()) {
            taskNodeRepository.deleteAllByIds(new ArrayList<>(fromNodeIds));
            entityManager.clear();
        }

        // Now delete the node itself
        taskNodeRepository.deleteById(taskNodeId);
    }

    @Transactional
    public void deleteAnswersConnectionEdges(List<UUID> taskNodeIds) {
        logger.info("Deleting task nodes' answer connection edges: {}", taskNodeIds);

        // Find all edges connected to this node
        List<UUID> edgesToDeleteTo = taskEdgeRepository.findAllIdsByToNodeIdIn(taskNodeIds);
        List<UUID> edgeToDeleteFrom = taskEdgeRepository.findAllIdsByFromNodeIdIn(taskNodeIds);

        Set<UUID> allEdgeIdsToDelete = new HashSet<>();
        allEdgeIdsToDelete.addAll(edgesToDeleteTo);
        allEdgeIdsToDelete.addAll(edgeToDeleteFrom);

        if (!allEdgeIdsToDelete.isEmpty()) {
            taskEdgeRepository.deleteAllByIds(new ArrayList<>(allEdgeIdsToDelete));
            entityManager.clear();
        }
    }

    private void deleteRelatedAnswerNodes(TaskNode existing, TaskNodeDTO taskNodeDTO) {
        if (taskNodeDTO.getNodeValue() == null) {
            return;
        }
        TaskNodeValueDTO incomingValue = taskNodeDTO.getNodeValue();
        TaskDocumentMetadataDTO incomingMetadata = incomingValue.getDocumentMetadata();

        // Handle nulls for existing values
        TaskNodeValueDTO existingValue = existing.getNodeValue() != null ? existing.getNodeValue() : new TaskNodeValueDTO();
        TaskDocumentMetadataDTO existingMetadata = existingValue.getDocumentMetadata() != null ? existingValue.getDocumentMetadata() : new TaskDocumentMetadataDTO();


        TaskNodeCriteria.TaskNodeCriteriaBuilder criteriaBuilder = TaskNodeCriteria.builder()
                .taskId(existing.getTaskId())
                .nodeTypeNames(List.of(TaskNodeTypeConstants.ANSWER));

        boolean shouldSearch = false;

        // Check for QUESTION node changes
        if (TaskNodeTypeConstants.QUESTION.equals(existing.getNodeType().getName())) {


            boolean messageChanged = incomingValue.getMessage() != null
                    && !incomingValue.getMessage().equals(existingValue.getMessage());


            boolean supportingDocsChanged = isSupportingDocsChanged(incomingMetadata, existingMetadata);

            boolean insightConfigChanged = incomingValue.getInsightConfig() != null
                    && !Objects.equals(incomingValue.getInsightConfig(), existingValue.getInsightConfig());

            if (messageChanged || supportingDocsChanged || insightConfigChanged) {
                logger.info("Detected change in Question Message, Supporting Docs, or Insight Config. MessageChanged: {}, DocsChanged: {}, ConfigChanged: {}",
                        messageChanged, supportingDocsChanged, insightConfigChanged);
                criteriaBuilder.questionNodeIds(List.of(existing.getId()));
                shouldSearch = true;
            }
        }

        // Check for DOCUMENT node changes
        if (TaskNodeTypeConstants.DOCUMENT.equals(existing.getNodeType().getName())) {

            boolean supportingDocsChanged = isSupportingDocsChanged(incomingMetadata, existingMetadata);

            boolean promptChanged = incomingMetadata != null && incomingMetadata.getPrompt() != null
                    && !incomingMetadata.getPrompt().equals(existingMetadata.getPrompt());

            if (supportingDocsChanged || promptChanged) {
                criteriaBuilder.documentNodeIds(List.of(existing.getId()));
                shouldSearch = true;
            }
        }

        if (!shouldSearch) {
            return;
        }

        TaskNodeCriteria criteria = criteriaBuilder.build();
        Page<TaskNode> answerNodes = getTaskNodesByCriteria(criteria, Pageable.unpaged());

        if (!answerNodes.isEmpty()) {
            logger.info("Deleting {} answer nodes linked to updated node {}",
                    answerNodes.getTotalElements(), existing.getId());
            deleteAnswerTaskNodes(answerNodes);
        }
    }

    private static boolean isSupportingDocsChanged(TaskDocumentMetadataDTO incomingMetadata, TaskDocumentMetadataDTO existingMetadata) {
        if (incomingMetadata == null) {
            return false;
        }
        Set<UUID> incomingDocsSet = incomingMetadata.getSupportingDocumentIds() != null
                ? new HashSet<>(incomingMetadata.getSupportingDocumentIds())
                : new HashSet<>();
        Set<UUID> existingDocsSet = existingMetadata.getSupportingDocumentIds() != null
                ? new HashSet<>(existingMetadata.getSupportingDocumentIds())
                : new HashSet<>();

        return incomingMetadata.getSupportingDocumentIds() != null
                && !incomingDocsSet.equals(existingDocsSet);
    }

    /** Applies missing defaults and validates that a question's insight configuration is ready to be saved. */
    private void prepareQuestionInsightConfigForSave(TaskNodeValueDTO value) throws GendoxException {
        if (value == null) {
            throw new GendoxException("QUESTION_VALUE_REQUIRED", "Question node value is required", HttpStatus.BAD_REQUEST);
        }
        if (value.getInsightConfig() == null) {
            value.setInsightConfig(InsightConfigDTO.generatedText());
        }
        InsightConfigDTO config = value.getInsightConfig();
        if (config.getVersion() == null) config.setVersion(1);
        if (config.getAnswerMode() == null) config.setAnswerMode(InsightAnswerMode.GENERATED_TEXT);
        if (config.getAnswerMode() == InsightAnswerMode.AUTO) {
            throw new GendoxException("AUTO_MODE_MUST_BE_RESOLVED",
                    "Auto answer mode must be resolved before the question is saved", HttpStatus.BAD_REQUEST);
        }
        if (config.getAnswerMode() != InsightAnswerMode.DECISION) return;

        DecisionQuestionConfigDTO decision = config.getDecision();
        if (decision == null || decision.getKind() == null || !StringUtils.hasText(decision.getInstructions())) {
            throw new GendoxException("INVALID_DECISION_QUESTION",
                    "Decision type and instructions are required", HttpStatus.BAD_REQUEST);
        }
        boolean valid = switch (decision.getKind()) {
            case BOOLEAN -> true;
            case CHOICE -> decision.getChoices() != null
                    && decision.getChoices().size() >= 2
                    && decision.getChoices().size() <= 255;
            case SCORE -> decision.getScoreCriteria() != null
                    && decision.getScoreCriteria().size() >= 2
                    && decision.getScoreCriteria().size() <= 10;
        };
        if (!valid) {
            throw new GendoxException("INVALID_DECISION_CRITERIA",
                    "Choice decisions need at least two options; ratings need two to ten ordered labels",
                    HttpStatus.BAD_REQUEST);
        }
    }


    /**
     * Returns the current maximum 'order' value among task nodes of a given taskId.
     * Assumes 'order' is stored inside TaskNode.nodeValue (JSON).
     */
    public Integer findMaxOrderByTaskId(UUID taskId) {
        return taskNodeRepository.findMaxOrderByTaskId(taskId);
    }

    public Page<TaskDocumentQuestionsDTO> getDocumentsGroupedWithQuestions(TaskNodeCriteria criteria, Pageable pageable) {
        List<UUID> questionNodeIdsFilter = criteria.getQuestionNodeIds();
        if (questionNodeIdsFilter != null && questionNodeIdsFilter.isEmpty()) {
            questionNodeIdsFilter = null;
        }

        TaskNodeCriteria documentsCriteria = documentCriteria(criteria);
        Page<TaskNode> documents = taskNodeRepository.findAll(TaskNodePredicates.build(documentsCriteria), pageable);


        TaskNodeCriteria questionsCriteria = TaskNodeCriteria.builder()
                .taskId(criteria.getTaskId())
                .nodeTypeNames(List.of(TaskNodeTypeConstants.QUESTION))
                .nodeIds(questionNodeIdsFilter)
                .build();

        // bring all questions for the task
        Page<TaskNode> questions = taskNodeRepository.findAll(TaskNodePredicates.build(questionsCriteria), Pageable.unpaged());


        List<TaskDocumentQuestionsDTO> documentsGroupedWithQuestions = documents.stream()
                .map(docNode -> TaskDocumentQuestionsDTO.builder()
                        .taskId(criteria.getTaskId())
                        .documentNode(docNode)
                        .questionNodes(new ArrayList<>(questions.getContent()))
                        .build())
                .collect(Collectors.toList());


        Page<TaskDocumentQuestionsDTO> documentsPage = new PageImpl<>(documentsGroupedWithQuestions, pageable, documents.getTotalElements());


        return documentsPage;
    }

    public Page<TaskDocumentMetadataDTO> getTaskDocumentMetadataByCriteria(TaskNodeCriteria criteria, Pageable pageable) throws GendoxException {
        logger.trace("Fetching task document metadata by criteria: {}", criteria);

        Page<TaskNode> nodesPage = taskNodeRepository.findAll(TaskNodePredicates.build(documentCriteria(criteria)), pageable);
        Map<UUID, DocumentInstance> documentsById = getDocumentsById(nodesPage);

        List<TaskDocumentMetadataDTO> metadataList = nodesPage.stream()
                .map(node -> {
                    TaskDocumentMetadataDTO.TaskDocumentMetadataDTOBuilder builder = TaskDocumentMetadataDTO.builder()
                            .taskNodeId(node.getId())
                            .taskNode(node)
                            .documentInstance(documentsById.get(node.getDocumentId()));

                    if (node.getNodeValue() != null) {
                        if (node.getNodeValue().getDocumentMetadata() != null) {
                            builder.prompt(node.getNodeValue().getDocumentMetadata().getPrompt());
                            builder.structure(node.getNodeValue().getDocumentMetadata().getStructure());
                            builder.pageFrom(node.getNodeValue().getDocumentMetadata().getPageFrom());
                            builder.pageTo(node.getNodeValue().getDocumentMetadata().getPageTo());
                            builder.allPages(node.getNodeValue().getDocumentMetadata().getAllPages());
                        }
                    }
                    return builder.build();
                })
                .collect(Collectors.toList());

        return new PageImpl<>(metadataList, pageable, nodesPage.getTotalElements());
    }

    private Map<UUID, DocumentInstance> getDocumentsById(Page<TaskNode> nodesPage) throws GendoxException {
        List<UUID> documentIdsInvolved = nodesPage.stream()
                .map(TaskNode::getDocumentId)
                .filter(Objects::nonNull)
                .distinct()
                .toList();

        if (documentIdsInvolved.isEmpty()) {
            return Map.of();
        }
        DocumentCriteria documentCriteria = DocumentCriteria.builder()
                .documentInstanceIds(documentIdsInvolved.stream().map(UUID::toString).collect(Collectors.toList()))
                .build();
        Map<UUID, DocumentInstance> documentsById = documentService.getAllDocuments(documentCriteria, Pageable.unpaged())
                .stream()
                .collect(Collectors.toMap(DocumentInstance::getId, doc -> doc));

        return documentsById;
    }

    @Transactional
    public void reorderQuestionNodes(UUID taskId, UUID projectId, List<UUID> orderedQuestionNodeIds) throws GendoxException {

        if (orderedQuestionNodeIds == null || orderedQuestionNodeIds.isEmpty()) {
            throw new GendoxException("EMPTY_ORDER", "Ordered list is empty", HttpStatus.BAD_REQUEST);
        }


        // Load all QUESTION nodes of this task
        List<TaskNode> questionNodes = taskNodeRepository.findAllByTaskIdAndNodeTypeName(taskId, TaskNodeTypeConstants.QUESTION);

        if (questionNodes.size() != orderedQuestionNodeIds.size()) {
            throw new GendoxException("ORDER_SIZE_MISMATCH",
                    "Payload ids count does not match existing question nodes count",
                    HttpStatus.BAD_REQUEST);
        }

        // Validate: no duplicates in payload
        Set<UUID> payloadSet = new HashSet<>(orderedQuestionNodeIds);
        if (payloadSet.size() != orderedQuestionNodeIds.size()) {
            throw new GendoxException("DUPLICATE_IDS", "Duplicate ids in payload", HttpStatus.BAD_REQUEST);
        }

        // Validate: payload ids == existing ids
        Set<UUID> existingSet = questionNodes.stream().map(TaskNode::getId).collect(Collectors.toSet());
        if (!existingSet.equals(payloadSet)) {
            throw new GendoxException("INVALID_IDS", "Payload ids do not match task question nodes", HttpStatus.BAD_REQUEST);
        }

        // Apply order = index (choose if you want 1-based or 0-based)
        // Your createTaskNode uses max + 1 => looks like 1-based order.
        for (int i = 0; i < orderedQuestionNodeIds.size(); i++) {
            UUID nodeId = orderedQuestionNodeIds.get(i);
            int newOrder = i + 1; // keep consistent with existing logic
            taskNodeRepository.updateNodeOrder(nodeId, newOrder);
        }
    }


}
