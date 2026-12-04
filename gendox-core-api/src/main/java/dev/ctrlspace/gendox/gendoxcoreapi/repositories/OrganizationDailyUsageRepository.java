package dev.ctrlspace.gendox.gendoxcoreapi.repositories;

import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationDailyUsage;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.DailyUsageAggregationResultDTO;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.querydsl.QuerydslPredicateExecutor;
import org.springframework.stereotype.Repository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.LocalDate;
import java.util.Date;
import java.util.List;


import java.util.UUID;

@Repository
public interface OrganizationDailyUsageRepository extends JpaRepository<OrganizationDailyUsage, UUID>, QuerydslPredicateExecutor<OrganizationDailyUsage> {

    @Query("SELECT SUM(o.messages) FROM OrganizationDailyUsage o " +
            "WHERE o.organizationId = :organizationId " +
            "AND o.date BETWEEN :startDate AND :endDate")
    Long sumMessagesByOrganizationIdAndDateBetween(@Param("organizationId") UUID organizationId,
                                                   @Param("startDate") Date startDate,
                                                   @Param("endDate") Date endDate);


    @Query("SELECT SUM(o.storageMb) FROM OrganizationDailyUsage o " +
            "WHERE o.organizationId = :organizationId " +
            "AND o.date BETWEEN :startDate AND :endDate")
    Long sumStorageMbByOrganizationIdAndDateBetween(@Param("organizationId") UUID organizationId,
                                                    @Param("startDate") Date startDate,
                                                    @Param("endDate") Date endDate);

    @Query("SELECT SUM(o.documentUploads) FROM OrganizationDailyUsage o " +
            "WHERE o.organizationId = :organizationId " +
            "AND o.date BETWEEN :startDate AND :endDate")
    Long sumDocumentUploadsByOrganizationIdAndDateBetween(@Param("organizationId") UUID organizationId,
                                                          @Param("startDate") Date startDate,
                                                          @Param("endDate") Date endDate);


    @Query(value = """
    WITH batch AS (
      SELECT id, audit_log_id
      FROM gendox_core.audit_log_queue
      ORDER BY id
      LIMIT :batchSize
      FOR UPDATE SKIP LOCKED
    ),
    logs AS (
      SELECT al.*
      FROM batch b
      JOIN gendox_core.audit_logs al ON al.id = b.audit_log_id
    ),
    agg AS (
      SELECT
        al.organization_id,
        COALESCE(al.created_at::date, now()::date) AS date_key,
        SUM(CASE WHEN al.type_id = (SELECT id FROM gendox_core.types WHERE type_category='AUDIT_LOG_TYPE' AND name='COMPLETION_RESPONSE') THEN 1 ELSE 0 END) AS messages,
        SUM(CASE WHEN al.type_id = (SELECT id FROM gendox_core.types WHERE type_category='AUDIT_LOG_TYPE' AND name='DOCUMENT_CREATE') THEN 1
                 WHEN al.type_id = (SELECT id FROM gendox_core.types WHERE type_category='AUDIT_LOG_TYPE' AND name='DOCUMENT_DELETE') THEN -1
                 ELSE 0 END) AS document_uploads,
        SUM(CASE WHEN al.type_id = (SELECT id FROM gendox_core.types WHERE type_category='AUDIT_LOG_TYPE' AND name='CREATE_DOCUMENT_SECTIONS') THEN COALESCE(al.audit_value,1) ELSE 0 END) AS document_sections,
        COALESCE(SUM(CASE
          WHEN al.type_id = (SELECT id FROM gendox_core.types WHERE type_category='AUDIT_LOG_TYPE' AND name='DOCUMENT_CREATE') THEN COALESCE(al.audit_value,0)
          WHEN al.type_id = (SELECT id FROM gendox_core.types WHERE type_category='AUDIT_LOG_TYPE' AND name='DOCUMENT_DELETE') THEN -COALESCE(al.audit_value,0)
          ELSE 0 END),0) AS storage_mb
      FROM logs al
      GROUP BY al.organization_id, date_key
    ),
    upsert AS (
      INSERT INTO gendox_core.organization_daily_usage
        (organization_id, date, messages, document_uploads, document_sections, storage_mb)
      SELECT organization_id, date_key, messages, document_uploads, document_sections, storage_mb
      FROM agg
      ORDER BY organization_id, date_key
      ON CONFLICT (organization_id, date) DO UPDATE
        SET messages          = gendox_core.organization_daily_usage.messages + EXCLUDED.messages,
            document_uploads  = gendox_core.organization_daily_usage.document_uploads + EXCLUDED.document_uploads,
            document_sections = gendox_core.organization_daily_usage.document_sections + EXCLUDED.document_sections,
            storage_mb        = gendox_core.organization_daily_usage.storage_mb + EXCLUDED.storage_mb
      RETURNING 1
    ),
    model_agg AS (
      -- the same batch per project and model, into daily_model_usage
      SELECT
        al.organization_id,
        al.project_id,
        al.ai_model_id,
        COALESCE(al.created_at::date, now()::date) AS date_key,
        COUNT(*) FILTER (WHERE t.name IN ('COMPLETION_RESPONSE', 'DECISION_RESPONSE', 'EMBEDDING_RESPONSE')) AS model_calls,
        COALESCE(SUM(al.token_count) FILTER (WHERE t.name IN ('COMPLETION_REQUEST', 'DECISION_REQUEST', 'EMBEDDING_RESPONSE')), 0) AS input_tokens,
        COALESCE(SUM(al.cached_token_count) FILTER (WHERE t.name = 'COMPLETION_REQUEST'), 0) AS cached_input_tokens,
        COALESCE(SUM(al.token_count) FILTER (WHERE t.name IN ('COMPLETION_RESPONSE', 'DECISION_RESPONSE')), 0) AS output_tokens,
        COUNT(*) FILTER (WHERE t.name = 'WEB_SEARCH') AS web_searches
      FROM logs al
      JOIN gendox_core.types t ON t.id = al.type_id
      WHERE al.organization_id IS NOT NULL
        AND t.name IN ('COMPLETION_REQUEST', 'COMPLETION_RESPONSE', 'DECISION_REQUEST', 'DECISION_RESPONSE',
                       'EMBEDDING_RESPONSE', 'WEB_SEARCH')
      GROUP BY al.organization_id, al.project_id, al.ai_model_id, date_key
    ),
    model_upsert AS (
      INSERT INTO gendox_core.daily_model_usage
        (organization_id, project_id, ai_model_id, date, model_calls, input_tokens, cached_input_tokens,
         output_tokens, web_searches)
      SELECT organization_id, project_id, ai_model_id, date_key, model_calls, input_tokens, cached_input_tokens,
             output_tokens, web_searches
      FROM model_agg
      ORDER BY organization_id, date_key, project_id, ai_model_id
      ON CONFLICT (organization_id, date,
                   (COALESCE(project_id, '00000000-0000-0000-0000-000000000000'::uuid)),
                   (COALESCE(ai_model_id, '00000000-0000-0000-0000-000000000000'::uuid)))
      DO UPDATE
        SET model_calls         = gendox_core.daily_model_usage.model_calls + EXCLUDED.model_calls,
            input_tokens        = gendox_core.daily_model_usage.input_tokens + EXCLUDED.input_tokens,
            cached_input_tokens = gendox_core.daily_model_usage.cached_input_tokens + EXCLUDED.cached_input_tokens,
            output_tokens       = gendox_core.daily_model_usage.output_tokens + EXCLUDED.output_tokens,
            web_searches        = gendox_core.daily_model_usage.web_searches + EXCLUDED.web_searches
      RETURNING 1
    ),
    del AS (
      DELETE FROM gendox_core.audit_log_queue q
      USING batch b
      WHERE q.id = b.id
      RETURNING 1
    )
    SELECT
      (SELECT COUNT(*) FROM batch)  AS taken,
      (SELECT COUNT(*) FROM upsert) AS upserts,
      (SELECT COUNT(*) FROM del)    AS deleted
    """, nativeQuery = true)
    DailyUsageAggregationResultDTO aggregateDailyUsage(@Param("batchSize") int batchSize);

    // [date, projectId, projectName, model, modelCalls, inputTokens, outputTokens, webSearches, cost] per day, project
    // and model; the cost uses the model's current prices
    @Query(value = """
            SELECT u.date, u.project_id, p.name, m.model,
                   sum(u.model_calls), sum(u.input_tokens), sum(u.output_tokens), sum(u.web_searches),
                   sum((u.input_tokens - u.cached_input_tokens) * coalesce(m.input_price_per_1m, 0)
                       + u.cached_input_tokens * coalesce(m.cached_input_price_per_1m, m.input_price_per_1m, 0)
                       + u.output_tokens * coalesce(m.output_price_per_1m, 0)) / 1000000
            FROM gendox_core.daily_model_usage u
                     LEFT JOIN gendox_core.projects p ON p.id = u.project_id
                     LEFT JOIN gendox_core.ai_models m ON m.id = u.ai_model_id
            WHERE u.organization_id = :organizationId AND u.date BETWEEN :fromDate AND :toDate
            GROUP BY u.date, u.project_id, p.name, m.model
            ORDER BY u.date
            """, nativeQuery = true)
    List<Object[]> findModelUsage(@Param("organizationId") UUID organizationId,
                                  @Param("fromDate") LocalDate fromDate,
                                  @Param("toDate") LocalDate toDate);
}
