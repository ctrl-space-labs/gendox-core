package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import dev.ctrlspace.gendox.gendoxcoreapi.model.EmbeddingGroup;
import jakarta.transaction.Transactional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface EmbeddingGroupRepository extends JpaRepository<EmbeddingGroup, UUID>, QuerydslPredicateExecutor<EmbeddingGroup> {

    // Writers lock the existing section even when it has no embedding group yet.
    @Query(value = """
            select s.id from gendox_core.document_instance_sections s
            join gendox_core.project_documents p on p.document_id = s.document_instance_id
            where s.id = :sectionId and p.project_id = :projectId
            for no key update of s
            """, nativeQuery = true)
    Optional<UUID> lockSection(UUID sectionId, UUID projectId);

    @Query("SELECT eg.sectionId FROM EmbeddingGroup eg WHERE eg.embeddingId = :embeddingId")
    UUID findSectionIdByEmbeddingId(@Param("embeddingId") UUID embeddingId);

    EmbeddingGroup findByEmbeddingId(@Param("embeddingId") UUID embeddingId);

    @Query("SELECT eg " +
            "FROM EmbeddingGroup eg " +
            "WHERE (eg.sectionId is not null and eg.sectionId = :sectionId) " +
            "   OR (eg.messageId is not null and eg.messageId = :messageId) " +
            "ORDER BY eg.updatedAt DESC NULLS LAST, eg.id LIMIT 1")
    Optional<EmbeddingGroup> findBySectionIdOrMessageId(@Param("sectionId") UUID sectionId, @Param("messageId") UUID messageId);


    List<EmbeddingGroup> findBySectionId(UUID sectionId);

    record SectionHash(UUID sectionId, UUID modelId, String hash) {}

    @Query("""
            select eg.sectionId, eg.semanticSearchModelId, eg.embeddingSha256Hash
            from EmbeddingGroup eg
            where eg.sectionId in :sectionIds
            order by eg.updatedAt desc nulls last, eg.id
            """)
    List<SectionHash> findSectionHashes(List<UUID> sectionIds);

    @Query("SELECT eg FROM EmbeddingGroup eg WHERE eg.sectionId IN :sectionIds ORDER BY eg.updatedAt DESC NULLS LAST, eg.id")
    List<EmbeddingGroup> findAllBySectionIdIn(@Param("sectionIds") List<UUID> sectionIds);

    @Modifying
    @Query("DELETE FROM EmbeddingGroup eg WHERE eg.sectionId IN :sectionIds")
    void bulkDeleteBySectionIds(@Param("sectionIds") List<UUID> sectionIds);

    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query(value = """
            WITH del_groups
                AS (
                DELETE FROM gendox_core.embedding_group eg
                    USING gendox_core.document_instance_sections ds
                    WHERE eg.section_id = ds.id AND ds.document_instance_id = :documentId
                    RETURNING 1)
            DELETE
            FROM gendox_core.embedding eg
            USING gendox_core.document_instance_sections ds
            WHERE eg.section_id = ds.id
              AND ds.document_instance_id = :documentId
            """,
            nativeQuery = true)
    int deleteGroupsAndEmbeddingsByDocumentId(@Param("documentId") UUID documentId);

}
