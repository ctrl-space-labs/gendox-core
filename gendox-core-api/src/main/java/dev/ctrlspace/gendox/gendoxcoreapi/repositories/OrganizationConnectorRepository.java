package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import com.querydsl.core.types.Predicate;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationConnector;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Repository
public interface OrganizationConnectorRepository
        extends JpaRepository<OrganizationConnector, UUID>, QuerydslPredicateExecutor<OrganizationConnector> {

    // Each tool call must see revocations made since the completion first loaded the catalog.
    @Override
    @Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
    List<OrganizationConnector> findAll(Predicate predicate);
}
