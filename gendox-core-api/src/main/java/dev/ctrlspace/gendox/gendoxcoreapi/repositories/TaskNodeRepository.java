package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import dev.ctrlspace.gendox.gendoxcoreapi.model.TaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.taskDTOs.DocumentNodeAnswerPagesDTO;
import jakarta.transaction.Transactional;
import org.springframework.data.domain.Page;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import org.springframework.data.domain.Pageable;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

@Repository
public interface TaskNodeRepository extends JpaRepository<TaskNode, UUID>, QuerydslPredicateExecutor<TaskNode>, TaskNodeRepositoryCustom {

    Page<TaskNode> findAllByTaskId(UUID taskId, Pageable pageable);

    @Modifying
    @Transactional
    @Query(nativeQuery = true,
            value = "DELETE FROM gendox_core.task_nodes n WHERE n.id IN :ids")
    void deleteAllByIds(@Param("ids") List<UUID> ids);

    @Query(value = """
                SELECT (COUNT(DISTINCT n.id) = cardinality(CAST(:taskNodeIds AS uuid[]))) AS all_belong
                FROM gendox_core.task_nodes n
                JOIN gendox_core.tasks t ON t.id = n.task_id
                WHERE n.id = ANY(CAST(:taskNodeIds AS uuid[]))
                  AND t.project_id = ANY(CAST(:projectIds AS uuid[]))
            """, nativeQuery = true)
    boolean areAllNodeIdsInAnyProject(@Param("taskNodeIds") UUID[] taskNodeIds, @Param("projectIds") UUID[] projectIds);

    @Query("SELECT tn FROM TaskNode tn WHERE tn.taskId = :taskId AND tn.nodeType.name = :nodeTypeName")
    List<TaskNode> findAllByTaskIdAndNodeTypeName(@Param("taskId") UUID taskId, @Param("nodeTypeName") String nodeTypeName);

    @Query("SELECT tn FROM TaskNode tn WHERE tn.taskId = :taskId AND tn.documentId IN :documentIds AND tn.nodeType.name = :nodeTypeName")
    List<TaskNode> findAllByTaskIdAndDocumentIdInAndNodeTypeName(@Param("taskId") UUID taskId,
                                                                 @Param("documentIds") Collection<UUID> documentIds,
                                                                 @Param("nodeTypeName") String nodeTypeName);

    @Query("SELECT tn FROM TaskNode tn WHERE tn.documentId = :documentId AND tn.nodeType.name = :nodeTypeName")
    List<TaskNode> findAllByDocumentIdAndNodeTypeName(@Param("documentId") UUID documentId, @Param("nodeTypeName") String nodeTypeName);

    @Query("select e.fromNode from TaskEdge e where e.toNode.id = :toNodeId")
    List<TaskNode> findNodesPointingTo(@Param("toNodeId") UUID toNodeId);



    @Query(value = """
            SELECT COUNT(*)
            FROM gendox_core.task_nodes docs
            CROSS JOIN gendox_core.task_nodes questions
            WHERE docs.task_id = :taskId
              AND questions.task_id = :taskId
              AND docs.node_type_id = :documentNodeTypeId
              AND questions.node_type_id = :questionNodeTypeId
            """, nativeQuery = true)
    long countDocumentQuestionPairs(
            @Param("taskId") UUID taskId,
            @Param("documentNodeTypeId") Long documentNodeTypeId,
            @Param("questionNodeTypeId") Long questionNodeTypeId);


    @Query(value = """
            SELECT COALESCE(MAX((node_value->>'order')::int), 0)
            FROM gendox_core.task_nodes
            WHERE task_id = :taskId
            """, nativeQuery = true)
    Integer findMaxOrderByTaskId(@Param("taskId") UUID taskId);


    @Query("""
              select answerNode
                from TaskEdge edgeDoc
                join edgeDoc.fromNode answerNode
                join edgeDoc.toNode docNode
                join TaskEdge edgeQues on edgeQues.fromNode = answerNode
                join edgeQues.toNode quesNode
               where edgeDoc.relationType.name = 'ANSWERS'
                 and edgeQues.relationType.name = 'ANSWERS'
                 and answerNode.taskId = :taskId
                 and docNode.id in :documentNodeIds
                 and quesNode.id in :questionNodeIds
            """)
    Page<TaskNode> findAnswerNodesByDocumentIdsAndQuestionIds(
            @Param("taskId") UUID taskId,
            @Param("documentNodeIds") List<UUID> documentNodeIds,
            @Param("questionNodeIds") List<UUID> questionNodeIds,
            Pageable pageable
    );

    @Query(value = """
            select d.* from gendox_core.task_nodes d
            where d.task_id = :taskId and d.node_type_id = :documentTypeId and d.id in :documentIds
              and (d.node_value #>> '{documentMetadata,pageFrom}' is not null
                or d.node_value #>> '{documentMetadata,pageTo}' is not null
                or d.node_value #>> '{documentMetadata,insightsSummary}' is not null)
            """, nativeQuery = true)
    List<TaskNode> findDocumentsWithPageRangeOrSummary(UUID taskId, Long documentTypeId, Collection<UUID> documentIds);

    @Query(value = """
            select jsonb_extract_path_text(node_value, 'nodeQuestionId')::uuid
            from gendox_core.task_nodes
            where task_id = :taskId and node_type_id = :answerTypeId
              and jsonb_extract_path_text(node_value, 'nodeDocumentId') = :documentId
            """, nativeQuery = true)
    Set<UUID> findAnsweredQuestionIds(UUID taskId, Long answerTypeId, String documentId);

    @Query(value = """
            SELECT
                tnd.id AS taskDocumentNodeId,
                di.number_of_pages AS documentPages,
                COUNT(tna.id) AS numberOfNodePages,
                COALESCE(MAX((tna.node_value ->> 'order')::int), 0) AS maxNodePage
            FROM gendox_core.task_nodes tnd
                INNER JOIN gendox_core.document_instance di ON tnd.document_id = di.id
                LEFT JOIN gendox_core.task_nodes tna
                    ON (tna.node_value ->> 'nodeDocumentId')::uuid = tnd.id
                   AND tna.task_id = tnd.task_id
                   AND tna.node_type_id = :answerNodeTypeId
            WHERE tnd.task_id = :taskId
            AND tnd.node_type_id = :documentNodeTypeId
            GROUP BY tnd.id, di.number_of_pages
            """, nativeQuery = true)
    List<Object[]> findDocumentNodeAnswerPagesByTaskId(
            @Param("taskId") UUID taskId,
            @Param("documentNodeTypeId") Long documentNodeTypeId,
            @Param("answerNodeTypeId") Long answerNodeTypeId);


    @Modifying
    @Transactional
    @Query(value = """
    UPDATE gendox_core.task_nodes
    SET node_value = jsonb_set(
        COALESCE(node_value, '{}'::jsonb),
        '{order}',
        to_jsonb(CAST(:orderValue AS int)),
        true
    )
    WHERE id = :nodeId
    """, nativeQuery = true)
    void updateNodeOrder(@Param("nodeId") UUID nodeId, @Param("orderValue") Integer orderValue);

}
