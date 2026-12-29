package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.model.TaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.TaskNodeCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TaskEdgeRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TaskNodeRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.TaskNodeRepositoryCustom.AnswerRef;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TaskAnswerCleanupTest {

    @Mock TaskNodeRepository nodes;
    @Mock TaskEdgeRepository edges;
    @Mock TypeService types;
    @InjectMocks TaskNodeService service;

    @Test
    void continuesWhenEveryAnswerInTheFirstBatchIsOutsideTheDocumentRange() {
        UUID taskId = UUID.randomUUID();
        TaskNodeCriteria selection = TaskNodeCriteria.builder().taskId(taskId).build();
        TaskNode document = new TaskNode();
        document.setId(UUID.randomUUID());
        document.getNodeValue().getDocumentMetadata().setPageFrom(1001);
        Type type = new Type();
        type.setId(127L);
        when(types.getTaskNodeTypeByName("DOCUMENT")).thenReturn(type);
        when(nodes.findDocumentsWithPageRangeOrSummary(eq(taskId), eq(127L), any())).thenReturn(List.of(document));

        var first = IntStream.rangeClosed(1, 1000)
                .mapToObj(page -> new AnswerRef(new UUID(0, page), document.getId(), page))
                .toList();
        var last = new AnswerRef(new UUID(0, 1001), document.getId(), 1001);
        when(nodes.findAnswersAfter(any(), isNull(), eq(1000))).thenReturn(first);
        when(nodes.findAnswersAfter(any(), eq(first.getLast().id()), eq(1000))).thenReturn(List.of(last));

        UUID cursor = service.clearAnswersForRegeneration(selection, null).orElseThrow();
        assertEquals(first.getLast().id(), cursor);
        verifyNoInteractions(edges);
        verify(nodes, never()).deleteAllByIds(any());

        assertTrue(service.clearAnswersForRegeneration(selection, cursor).isEmpty());
        var order = inOrder(edges, nodes);
        order.verify(edges).deleteConnectedTo(List.of(last.id()));
        order.verify(nodes).deleteAllByIds(List.of(last.id()));
    }
}
