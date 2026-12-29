package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import com.querydsl.jpa.impl.JPAQueryFactory;
import dev.ctrlspace.gendox.gendoxcoreapi.model.QTaskNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.TaskNodeCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.TaskNodePredicates;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

@Repository
@Transactional(readOnly = true)
public class TaskNodeRepositoryCustomImpl implements TaskNodeRepositoryCustom {

    private final JPAQueryFactory queryFactory;

    @Autowired
    public TaskNodeRepositoryCustomImpl(JPAQueryFactory queryFactory) {
        this.queryFactory = queryFactory;
    }

    @Override
    public List<AnswerRef> findAnswersAfter(TaskNodeCriteria criteria, UUID afterId, int limit) {
        QTaskNode node = QTaskNode.taskNode;
        var document = TaskNodePredicates.nodeDocumentIdText();
        var page = TaskNodePredicates.nodeOrder();
        // An offset would skip rows as each committed batch disappears.
        return queryFactory.select(node.id, document, page)
                .from(node)
                .where(TaskNodePredicates.build(criteria), document.isNotNull(),
                        afterId == null ? null : node.id.gt(afterId))
                .orderBy(node.id.asc())
                .limit(limit)
                .fetch().stream()
                .map(row -> new AnswerRef(row.get(node.id), UUID.fromString(row.get(document)), row.get(page)))
                .toList();
    }
}
