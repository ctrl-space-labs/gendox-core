package dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications;

import com.querydsl.core.types.ExpressionUtils;
import com.querydsl.core.types.Predicate;
import dev.ctrlspace.gendox.gendoxcoreapi.model.QAgentAutomation;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.AutomationCriteria;

public class AutomationPredicates {
    private static final QAgentAutomation automation = QAgentAutomation.agentAutomation;

    public static Predicate build(AutomationCriteria criteria) {
        return ExpressionUtils.allOf(
                automation.organizationId.eq(criteria.getOrganizationId()),
                automation.projectId.eq(criteria.getProjectId()),
                automation.ownerId.eq(criteria.getOwnerId()),
                automation.retired.isFalse(),
                criteria.getId() == null ? null : automation.id.eq(criteria.getId()));
    }
}
