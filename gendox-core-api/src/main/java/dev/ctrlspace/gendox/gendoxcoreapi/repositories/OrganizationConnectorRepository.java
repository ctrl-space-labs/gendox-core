package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationConnector;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

@Repository
public interface OrganizationConnectorRepository
        extends JpaRepository<OrganizationConnector, UUID>,
                QuerydslPredicateExecutor<OrganizationConnector> {

    @Query("select c from OrganizationConnector c where c.organizationId = :organizationId and c.connectionName is null")
    List<OrganizationConnector> findAllByOrganizationId(UUID organizationId);

    @Query("""
            select c from OrganizationConnector c where c.organizationId = :organizationId
            and c.connectorType.name = :connectorTypeName and c.connectionName is null
            """)
    Optional<OrganizationConnector> findByOrganizationIdAndConnectorType_Name(UUID organizationId, String connectorTypeName);

    Optional<OrganizationConnector> findByOrganizationIdAndProjectIdAndConnectionName(
            UUID organizationId, UUID projectId, String connectionName);

    @Query("""
            select c from OrganizationConnector c where c.organizationId = :organizationId
            and c.connectionName is not null and (c.projectId is null or c.projectId = :projectId)
            """)
    // A tool call must see revocations made since the completion first loaded the catalog.
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    List<OrganizationConnector> findConnections(UUID organizationId, UUID projectId);
}
