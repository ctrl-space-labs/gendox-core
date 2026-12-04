package dev.ctrlspace.gendox.gendoxcoreapi.model;

import jakarta.persistence.*;
import org.springframework.data.annotation.CreatedBy;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedBy;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@EntityListeners(AuditingEntityListener.class)
@Table(name = "audit_logs", schema = "gendox_core")
public class AuditLogs {
    @Id
    @GeneratedValue(strategy = GenerationType.SEQUENCE, generator = "audit_logs_id_seq")
    @SequenceGenerator( name = "audit_logs_id_seq", sequenceName = "gendox_core.audit_logs_id_seq", allocationSize = 50)
    @Column(name = "id")
    private Long id;
    @Basic
    @Column(name = "project_id")
    private UUID projectId;
    @Basic
    @Column(name = "user_id")
    private UUID userId;
    @Basic
    @Column(name = "token_count")
    private Long tokenCount;
    @ManyToOne
    @JoinColumn(name = "type_id", referencedColumnName = "id", nullable = false)
    private Type type;
    @Basic
    @Column(name = "trace_id")
    private String traceId;
    @Basic
    @Column(name = "span_id")
    private String spanId;
    @Basic
    @Column(name = "organization_id")
    private UUID organizationId;
    @Basic
    @Column(name = "audit_value")
    private Long auditValue;
    @Basic
    @Column(name = "created_at")
    @CreatedDate
    private Instant createdAt;
    @Basic
    @Column(name = "updated_at")
    @LastModifiedDate
    private Instant updatedAt;
    @Basic
    @Column(name = "created_by")
    @CreatedBy
    private UUID createdBy;
    @Basic
    @Column(name = "updated_by")
    @LastModifiedBy
    private UUID updatedBy;

    // think if makes sence to change this to
    @Basic
    @Column(name = "cached_token_count")
    private Long cachedTokenCount;
    @Basic
    @Column(name = "reasoning_token_count")
    private Long reasoningTokenCount;
    // The model that used tokenCount. No foreign key: it may point to a deleted model.
    @Basic
    @Column(name = "ai_model_id")
    private UUID aiModelId;

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public UUID getProjectId() {
        return projectId;
    }

    public void setProjectId(UUID projectId) {
        this.projectId = projectId;
    }

    public UUID getUserId() {
        return userId;
    }

    public void setUserId(UUID userId) {
        this.userId = userId;
    }

    public Long getTokenCount() {
        return tokenCount;
    }

    public void setTokenCount(Long tokenCount) {
        this.tokenCount = tokenCount;
    }

    public Type getType() {
        return type;
    }

    public void setType(Type type) {
        this.type = type;
    }

    public String getTraceId() {
        return traceId;
    }

    public void setTraceId(String traceId) {
        this.traceId = traceId;
    }

    public String getSpanId() {
        return spanId;
    }

    public void setSpanId(String spanId) {
        this.spanId = spanId;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public void setOrganizationId(UUID organizationId) {
        this.organizationId = organizationId;
    }

    public Long  getAuditValue() {return auditValue;}

    public void setAuditValue(Long  auditValue) {this.auditValue = auditValue;}

    public Instant getCreatedAt() {
        return createdAt;
    }

    public void setCreatedAt(Instant createdAt) {
        this.createdAt = createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(Instant updatedAt) {
        this.updatedAt = updatedAt;
    }

    public UUID getCreatedBy() {
        return createdBy;
    }

    public void setCreatedBy(UUID createdBy) {
        this.createdBy = createdBy;
    }

    public UUID getUpdatedBy() {
        return updatedBy;
    }

    public void setUpdatedBy(UUID updatedBy) {
        this.updatedBy = updatedBy;
    }

    public Long getCachedTokenCount() {
        return cachedTokenCount;
    }

    public void setCachedTokenCount(Long cachedTokenCount) {
        this.cachedTokenCount = cachedTokenCount;
    }

    public Long getReasoningTokenCount() {
        return reasoningTokenCount;
    }

    public void setReasoningTokenCount(Long reasoningTokenCount) {
        this.reasoningTokenCount = reasoningTokenCount;
    }

    public UUID getAiModelId() {
        return aiModelId;
    }

    public void setAiModelId(UUID aiModelId) {
        this.aiModelId = aiModelId;
    }


    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        AuditLogs auditLogs = (AuditLogs) o;
        return Objects.equals(id, auditLogs.id) && Objects.equals(projectId, auditLogs.projectId) && Objects.equals(userId, auditLogs.userId) && Objects.equals(tokenCount, auditLogs.tokenCount) && Objects.equals(type, auditLogs.type) && Objects.equals(traceId, auditLogs.traceId) && Objects.equals(spanId, auditLogs.spanId) && Objects.equals(organizationId, auditLogs.organizationId) && Objects.equals(auditValue, auditLogs.auditValue) && Objects.equals(createdAt, auditLogs.createdAt) && Objects.equals(updatedAt, auditLogs.updatedAt) && Objects.equals(createdBy, auditLogs.createdBy) && Objects.equals(updatedBy, auditLogs.updatedBy) && Objects.equals(cachedTokenCount, auditLogs.cachedTokenCount) && Objects.equals(reasoningTokenCount, auditLogs.reasoningTokenCount) && Objects.equals(aiModelId, auditLogs.aiModelId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, projectId, userId, tokenCount, type, traceId, spanId, organizationId, auditValue, createdAt, updatedAt, createdBy, updatedBy, cachedTokenCount, reasoningTokenCount, aiModelId);
    }
}
