package dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications;

import com.querydsl.core.types.ExpressionUtils;
import com.querydsl.core.types.Predicate;
import dev.ctrlspace.gendox.gendoxcoreapi.model.QOrganizationConnector;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.OrganizationConnectorCriteria;

public class OrganizationConnectorPredicates {
    private static final QOrganizationConnector connector = QOrganizationConnector.organizationConnector;

    public static Predicate build(OrganizationConnectorCriteria criteria) {
        return ExpressionUtils.allOf(
                connector.organizationId.eq(criteria.getOrganizationId()),
                project(criteria),
                name(criteria),
                criteria.getConnectorType() == null ? null : connector.connectorType.name.eq(criteria.getConnectorType()));
    }

    private static Predicate project(OrganizationConnectorCriteria criteria) {
        var organization = connector.projectId.isNull();
        if (criteria.getProjectId() == null) return organization;
        var project = connector.projectId.eq(criteria.getProjectId());
        return criteria.isIncludeDefaults() ? project.or(organization) : project;
    }

    private static Predicate name(OrganizationConnectorCriteria criteria) {
        if (criteria.getConnectionName() != null) return connector.connectionName.eq(criteria.getConnectionName());
        // The original connector API must never return a named connection's credentials.
        return criteria.isIncludeDefaults() ? connector.connectionName.isNotNull() : connector.connectionName.isNull();
    }
}
