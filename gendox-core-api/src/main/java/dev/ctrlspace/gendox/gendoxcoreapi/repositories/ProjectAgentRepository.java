package dev.ctrlspace.gendox.gendoxcoreapi.repositories;


import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

import java.util.Optional;
import java.util.UUID;

@Repository
public interface ProjectAgentRepository extends JpaRepository<ProjectAgent, UUID>, QuerydslPredicateExecutor<ProjectAgent> {

    @EntityGraph(attributePaths = {"project", "semanticSearchModel", "completionModel", "documentSplitterType", "aiTools"})
    ProjectAgent findByProjectId(UUID projectId);

    // Resolve the embedding settings before parallel workers leave the reader's Hibernate session.
    @EntityGraph(attributePaths = {"project", "semanticSearchModel.aiModelProvider",
            "semanticSearchModel.modelTierType", "semanticSearchModel.apiType"})
    ProjectAgent findTrainingAgentByProjectId(UUID projectId);

    //is public agent
    Boolean existsByProjectIdAndPrivateAgentIsFalse(UUID projectId);

    @Query("SELECT pa " +
            "       FROM ProjectAgent pa " +
            "       JOIN pa.project p JOIN p.projectDocuments pd " +
            "       WHERE pd.documentId = :documentInstanceId")
    Optional<ProjectAgent> findAgentByProjectDocumentInstanceId(@Param("documentInstanceId") UUID documentInstanceId);

    @Query("SELECT pa " +
            "    FROM ProjectAgent pa " +
            "    JOIN pa.project p " +
            "    JOIN ChatThreadDocument ctd ON ctd.project.id = p.id " +
            "    WHERE ctd.documentId = :documentInstanceId")
    Optional<ProjectAgent> findAgentByChatThreadDocumentInstanceId(@Param("documentInstanceId") UUID documentInstanceId);



}
