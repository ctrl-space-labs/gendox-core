package dev.ctrlspace.gendox.gendoxcoreapi.model;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;

import com.fasterxml.jackson.annotation.JsonManagedReference;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ContentPart;
//import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.MessageLocalContext;
import dev.ctrlspace.gendox.gendoxcoreapi.model.MessageLocalContext;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.annotation.CreatedDate;
import org.springframework.data.annotation.LastModifiedDate;
import org.springframework.data.jpa.domain.support.AuditingEntityListener;


import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

@Entity
@EntityListeners(AuditingEntityListener.class)
@Table(name = "message", schema = "gendox_core")
@AllArgsConstructor
@NoArgsConstructor(onConstructor_ = @JsonCreator)
@Builder(toBuilder = true)
public class Message {
    //    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Id
    @Column(name = "id")
    private UUID id;
    @Basic
    @Column(name = "value")
    private String value;
    @Basic
    @Column(name = "project_id")
    private UUID projectId;
    @Basic
    @Column(name = "thread_id")
    private UUID threadId;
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
    private UUID createdBy;
    @Basic
    @Column(name = "updated_by")
    private UUID updatedBy;
    @Basic
    @Column(name = "role")
    private String role;
    // the name of the tool to called in this message, if any
    @Basic
    @Column(name = "name")
    private String name;
    @Basic
    @Column(name = "tool_call_id")
    private String toolCallId;

    // if assistant message contains tool calls, this field will contain the json representation of the tool calls
    @JdbcTypeCode(SqlTypes.JSON)        // transform it to jsonb in postgresql
    @Column(name = "tool_calls", columnDefinition = "JSONB")
    private JsonNode toolCalls;

    // Normalized summary; provider-neutral, safe to render and to send as plain text.
    @Basic
    @Column(name = "reasoning_content")
    private String reasoningContent;

    // Provider's replay token (encrypted or signed), stored verbatim and never interpreted
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "reasoning_metadata", columnDefinition = "JSONB")
    private JsonNode reasoningMetadata;

    // Model that produced this message, if comes from an AI.
    @Basic
    @Column(name = "ai_model_id")
    private UUID aiModelId;

    // Returned with the live assistant message. Usage is persisted only in the audit log.
    @Transient
    @Setter
    @JsonProperty(access = JsonProperty.Access.READ_ONLY)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private Integer inputTokens;

    // 1 (👍) or -1 (👎) on an answer, with an optional comment
    @Basic
    @Column(name = "feedback")
    private Integer feedback;

    @Basic
    @Column(name = "feedback_comment")
    private String feedbackComment;

    //    @JsonBackReference(value = "message")
    @JsonManagedReference(value = "message")
    @OneToMany(mappedBy = "message")
    private List<MessageSection> messageSections;

    @JsonProperty("localContexts")
    @JsonManagedReference(value = "message_local_contexts")
    @OneToMany(mappedBy = "message", cascade = CascadeType.ALL, orphanRemoval = true)
    private List<MessageLocalContext> localContexts = new ArrayList<>();

    // TODO save this to database, find better name
    // List of additional files like images, documents, etc. that are associated with this message
    @Transient
    @JsonProperty("additionalResources")
    private List<ContentPart> additionalResources = new ArrayList<>();


    public UUID getId() {
        return id;
    }

    public void setId(UUID id) {
        this.id = id;
    }

    public String getValue() {
        return value;
    }

    public void setValue(String value) {
        this.value = value;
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

    public UUID getThreadId() {
        return threadId;
    }

    public void setThreadId(UUID threadId) {
        this.threadId = threadId;
    }

    public UUID getProjectId() {
        return projectId;
    }

    public void setProjectId(UUID projectId) {
        this.projectId = projectId;
    }

    public List<MessageSection> getMessageSections() {
        return messageSections;
    }

    public void setMessageSections(List<MessageSection> messageSections) {
        this.messageSections = messageSections;
    }

    public List<MessageLocalContext> getLocalContexts() {
        return localContexts;
    }

    public void setLocalContexts(List<MessageLocalContext> localContexts) {
        this.localContexts = localContexts;
    }

    @Transient
    public List<ContentPart> getAdditionalResources() {
        return additionalResources;
    }

    @Transient
    public void setAdditionalResources(List<ContentPart> additionalResources) {
        this.additionalResources = additionalResources;
    }

    public String getRole() {
        return role;
    }

    public void setRole(String role) {
        this.role = role;
    }

    public String getToolCallId() {
        return toolCallId;
    }

    public void setToolCallId(String toolCallId) {
        this.toolCallId = toolCallId;
    }

    public String getName() {
        return name;
    }

    public void setName(String name) {
        this.name = name;
    }

    public JsonNode getToolCalls() {
        return toolCalls;
    }

    public void setToolCalls(JsonNode toolCalls) {
        this.toolCalls = toolCalls;
    }

    public String getReasoningContent() {
        return reasoningContent;
    }

    public void setReasoningContent(String reasoningContent) {
        this.reasoningContent = reasoningContent;
    }

    public JsonNode getReasoningMetadata() {
        return reasoningMetadata;
    }

    public void setReasoningMetadata(JsonNode reasoningMetadata) {
        this.reasoningMetadata = reasoningMetadata;
    }

    public UUID getAiModelId() {
        return aiModelId;
    }

    public void setAiModelId(UUID aiModelId) {
        this.aiModelId = aiModelId;
    }

    public Integer getFeedback() {
        return feedback;
    }

    public void setFeedback(Integer feedback) {
        this.feedback = feedback;
    }

    public String getFeedbackComment() {
        return feedbackComment;
    }

    public void setFeedbackComment(String feedbackComment) {
        this.feedbackComment = feedbackComment;
    }


    @Override
    public boolean equals(Object o) {
        if (o == null || getClass() != o.getClass()) return false;
        Message message = (Message) o;
        return Objects.equals(id, message.id) && Objects.equals(value, message.value) && Objects.equals(projectId, message.projectId) && Objects.equals(threadId, message.threadId) && Objects.equals(createdAt, message.createdAt) && Objects.equals(updatedAt, message.updatedAt) && Objects.equals(createdBy, message.createdBy) && Objects.equals(updatedBy, message.updatedBy) && Objects.equals(role, message.role) && Objects.equals(name, message.name) && Objects.equals(toolCallId, message.toolCallId) && Objects.equals(toolCalls, message.toolCalls) && Objects.equals(messageSections, message.messageSections) && Objects.equals(localContexts, message.localContexts) && Objects.equals(additionalResources, message.additionalResources);
    }

    @Override
    public int hashCode() {
        return Objects.hash(id, value, projectId, threadId, createdAt, updatedAt, createdBy, updatedBy, role, name, toolCallId, toolCalls, messageSections, localContexts, additionalResources);
    }
}
