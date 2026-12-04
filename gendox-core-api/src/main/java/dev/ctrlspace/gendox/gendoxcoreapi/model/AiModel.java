package dev.ctrlspace.gendox.gendoxcoreapi.model;

import jakarta.persistence.*;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@EntityListeners(AuditingEntityListener.class)
@Table(name = "ai_models", schema = "gendox_core")
public class AiModel {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    @Column(name = "id", nullable = false)
    private UUID id;
    @Basic
    @Column(name = "model", nullable = false, length = -1)
    private String model;
    @Basic
    @Column(name = "url", nullable = true, length = -1)
    private String url;
    @Basic
    @Column(name = "name", nullable = true, length = -1)
    private String name;
//    @Basic
//    @Column(name = "api_key", nullable = true, length = -1)
//    private String apiKey;
    // USD per 1M tokens. The deprecated price column (input per 1K tokens) is no longer mapped.
    @Basic
    @Column(name = "input_price_per_1m", nullable = false)
    private BigDecimal inputPricePer1m = BigDecimal.ZERO;
    // Cache reads; null when the provider publishes no cached price
    @Basic
    @Column(name = "cached_input_price_per_1m")
    private BigDecimal cachedInputPricePer1m;
    // Reasoning included; null when not applicable (embeddings, rerankers) or unknown
    @Basic
    @Column(name = "output_price_per_1m")
    private BigDecimal outputPricePer1m;
    @Basic
    @Column(name = "created_at", nullable = true)
    @CreatedDate
    private Instant createdAt;
    @Basic
    @Column(name = "updated_at", nullable = true)
    @LastModifiedDate
    private Instant updatedAt;
    @Basic
    @Column(name = "description", nullable = false, length = -1)
    private String description;
    @ManyToOne
    @JoinColumn(name = "ai_model_type_id", referencedColumnName = "id", nullable = false)
    private Type aiModelType;

    @ManyToOne
    @JoinColumn(name = "model_tier_type_id", referencedColumnName = "id", nullable = false)
    private Type modelTierType;

    @Basic
    @Column(name = "organization_id", nullable = true)
    private UUID organizationId;

    @ManyToOne
    @JoinColumn(name = "ai_model_provider_id", referencedColumnName = "id", nullable = false)
    private AiModelProvider aiModelProvider;

    @ManyToOne
    @JoinColumn(name = "api_type_id", referencedColumnName = "id", nullable = false)
    private Type apiType;

    @Basic
    @Column(name = "is_active")
    private Boolean isActive;

    @Basic
    @Column(name = "supports_reasoning")
    private Boolean supportsReasoning;

    // none | minimal | low | medium | high
    @Basic
    @Column(name = "default_reasoning_effort")
    private String defaultReasoningEffort;

    // "system" | "developer"
    @Basic
    @Column(name = "system_role_name")
    private String systemRoleName;

    // False where the endpoint rejects temperature/top_p outright.
    @Basic
    @Column(name = "supports_sampling_params")
    private Boolean supportsSamplingParams;

    // Jurisdiction the model was trained in. Distinct from where it is hosted.
    @Basic
    @Column(name = "model_origin")
    private String modelOrigin;

    // Where inference runs: EU | US | GLOBAL.
    @Basic
    @Column(name = "hosting_region")
    private String hostingRegion;


    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public String getModel() {
        return model;
    }

    public void setModel(String model) {
        this.model = model;
    }

    public String getDescription() {
        return description;
    }

    public void setDescription(String description) {
        this.description = description;
    }


    public String getUrl() {
        return url;
    }

    public void setUrl(String url) {
        this.url = url;
    }


    public BigDecimal getInputPricePer1m() {
        return inputPricePer1m;
    }

    public void setInputPricePer1m(BigDecimal inputPricePer1m) {
        this.inputPricePer1m = inputPricePer1m;
    }

    public BigDecimal getCachedInputPricePer1m() {
        return cachedInputPricePer1m;
    }

    public void setCachedInputPricePer1m(BigDecimal cachedInputPricePer1m) {
        this.cachedInputPricePer1m = cachedInputPricePer1m;
    }

    public BigDecimal getOutputPricePer1m() {
        return outputPricePer1m;
    }

    public void setOutputPricePer1m(BigDecimal outputPricePer1m) {
        this.outputPricePer1m = outputPricePer1m;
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

    public Type getAiModelType() {
        return aiModelType;
    }

    public void setAiModelType(Type aiModelType) {
        this.aiModelType = aiModelType;
    }

    public Type getModelTierType() {
        return modelTierType;
    }

    public void setModelTierType(Type modelTierType) {
        this.modelTierType = modelTierType;
    }

    public UUID getOrganizationId() {
        return organizationId;
    }

    public void setOrganizationId(UUID organizationId) {
        this.organizationId = organizationId;
    }

    public Type getApiType() {
        return apiType;
    }

    public void setApiType(Type apiType) {
        this.apiType = apiType;
    }

    public AiModelProvider getAiModelProvider() {
        return aiModelProvider;
    }

    public void setAiModelProvider(AiModelProvider aiModelProvider) {
        this.aiModelProvider = aiModelProvider;
    }

    public Boolean getIsActive() {return isActive;}

    public void setIsActive(Boolean active) {isActive = active;}

    public Boolean getSupportsReasoning() {
        return supportsReasoning != null && supportsReasoning;
    }

    public void setSupportsReasoning(Boolean supportsReasoning) {
        this.supportsReasoning = supportsReasoning;
    }

    public String getDefaultReasoningEffort() {
        return defaultReasoningEffort;
    }

    public void setDefaultReasoningEffort(String defaultReasoningEffort) {
        this.defaultReasoningEffort = defaultReasoningEffort;
    }

    public String getSystemRoleName() {
        return systemRoleName == null ? "system" : systemRoleName;
    }

    public void setSystemRoleName(String systemRoleName) {
        this.systemRoleName = systemRoleName;
    }

    public Boolean getSupportsSamplingParams() {
        return supportsSamplingParams == null || supportsSamplingParams;
    }

    public void setSupportsSamplingParams(Boolean supportsSamplingParams) {
        this.supportsSamplingParams = supportsSamplingParams;
    }

    public String getModelOrigin() {
        return modelOrigin;
    }

    public void setModelOrigin(String modelOrigin) {
        this.modelOrigin = modelOrigin;
    }

    public String getHostingRegion() {
        return hostingRegion;
    }

    public void setHostingRegion(String hostingRegion) {
        this.hostingRegion = hostingRegion;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (o == null || getClass() != o.getClass()) return false;
        AiModel aiModel = (AiModel) o;
        return Objects.equals(id, aiModel.id) && Objects.equals(model, aiModel.model) && Objects.equals(url, aiModel.url) && Objects.equals(name, aiModel.name) && Objects.equals(inputPricePer1m, aiModel.inputPricePer1m) && Objects.equals(cachedInputPricePer1m, aiModel.cachedInputPricePer1m) && Objects.equals(outputPricePer1m, aiModel.outputPricePer1m) && Objects.equals(createdAt, aiModel.createdAt) && Objects.equals(updatedAt, aiModel.updatedAt) && Objects.equals(description, aiModel.description) && Objects.equals(aiModelType, aiModel.aiModelType) && Objects.equals(modelTierType, aiModel.modelTierType) && Objects.equals(organizationId, aiModel.organizationId) && Objects.equals(aiModelProvider, aiModel.aiModelProvider) && Objects.equals(isActive, aiModel.isActive);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, model, url, name, inputPricePer1m, cachedInputPricePer1m, outputPricePer1m, createdAt, updatedAt, description, aiModelType, modelTierType, organizationId, aiModelProvider, isActive);
    }
}
