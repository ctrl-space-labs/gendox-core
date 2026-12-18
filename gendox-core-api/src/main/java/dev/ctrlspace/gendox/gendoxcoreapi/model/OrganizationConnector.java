package dev.ctrlspace.gendox.gendoxcoreapi.model;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.EncryptedJsonConverter;
import jakarta.persistence.*;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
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
@Table(name = "organization_connectors", schema = "gendox_core")
public class OrganizationConnector {

    @GeneratedValue(strategy = GenerationType.UUID)
    @Id
    @Column(name = "id", nullable = false)
    private UUID id;

    @Basic
    @Column(name = "organization_id", nullable = false)
    private UUID organizationId;

    @Column(name = "connection_name")
    private String connectionName;

    @Column(name = "project_id")
    private UUID projectId;

    @ManyToOne
    @JoinColumn(name = "connector_type_id", referencedColumnName = "id", nullable = false)
    private Type connectorType;

    @Basic
    @Column(name = "is_active", nullable = false)
    private Boolean isActive = true;

    // JSON text, encrypted as a whole: it holds the connector's credentials
    @Convert(converter = EncryptedJsonConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "config", nullable = false, columnDefinition = "JSONB")
    private String config;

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

    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public void setOrganizationId(UUID organizationId) {
        this.organizationId = organizationId;
    }

    public String getConnectionName() { return connectionName; }

    public void setConnectionName(String connectionName) { this.connectionName = connectionName; }

    public UUID getProjectId() { return projectId; }

    public void setProjectId(UUID projectId) { this.projectId = projectId; }

    public Type getConnectorType() {
        return connectorType;
    }

    public void setConnectorType(Type connectorType) {
        this.connectorType = connectorType;
    }

    public Boolean getActive() {
        return isActive;
    }

    public void setActive(Boolean active) {
        isActive = active;
    }

    public String getConfig() {
        return config;
    }

    public void setConfig(String config) {
        this.config = config;
    }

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

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        OrganizationConnector that = (OrganizationConnector) o;
        return Objects.equals(id, that.id)
                && Objects.equals(organizationId, that.organizationId)
                && Objects.equals(connectionName, that.connectionName)
                && Objects.equals(projectId, that.projectId)
                && Objects.equals(connectorType, that.connectorType)
                && Objects.equals(isActive, that.isActive)
                && Objects.equals(config, that.config)
                && Objects.equals(createdAt, that.createdAt)
                && Objects.equals(updatedAt, that.updatedAt)
                && Objects.equals(createdBy, that.createdBy)
                && Objects.equals(updatedBy, that.updatedBy);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, organizationId, connectionName, projectId, connectorType, isActive, config,
                createdAt, updatedAt, createdBy, updatedBy);
    }
}
