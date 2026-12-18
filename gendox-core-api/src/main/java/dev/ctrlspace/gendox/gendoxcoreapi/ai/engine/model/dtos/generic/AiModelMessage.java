package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic;

import com.fasterxml.jackson.annotation.JsonCreator;


import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import tools.jackson.databind.JsonNode;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ContentPart;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.ObjectMapperUtil;
import jakarta.persistence.*;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;
import tools.jackson.core.type.TypeReference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;


@Entity
@SqlResultSetMapping(
        name = "AiModelMessageMapping",
        classes = {
                @ConstructorResult(
                        targetClass = AiModelMessage.class,
                        columns = {
                                @ColumnResult(name = "id", type = UUID.class),
                                @ColumnResult(name = "value", type = String.class),
                                @ColumnResult(name = "role", type = String.class),
                                @ColumnResult(name = "tool_call_id", type = String.class),
                                @ColumnResult(name = "name", type = String.class),
                                @ColumnResult(name = "tool_calls", type = JsonNode.class),
                                @ColumnResult(name = "created_at", type = Instant.class),
                                @ColumnResult(name = "reasoning_content", type = String.class),
                                @ColumnResult(name = "reasoning_metadata", type = JsonNode.class),
                                @ColumnResult(name = "ai_model_id", type = UUID.class)
                        }
                )
        }
)
@NamedNativeQuery(
        name = "AiModelMessage.findPreviousMessages",
        query = """
                WITH latest_summary AS (
                  SELECT created_at, id
                  FROM gendox_core.message
                  WHERE thread_id = :threadId AND created_at < :before
                    AND role = 'assistant' AND name = 'context_summary'
                  ORDER BY created_at DESC, id DESC
                  LIMIT 1
                )
                SELECT m.id, m.value, m.role, m.tool_call_id,
                       CASE WHEN m.id IS DISTINCT FROM s.id THEN m.name END AS name,
                       m.tool_calls, m.created_at,
                       CASE WHEN m.id IS DISTINCT FROM s.id THEN m.reasoning_content END AS reasoning_content,
                       CASE WHEN m.id IS DISTINCT FROM s.id THEN m.reasoning_metadata END AS reasoning_metadata,
                       m.ai_model_id
                FROM gendox_core.message m
                LEFT JOIN latest_summary s ON true
                WHERE m.thread_id = :threadId AND m.created_at < :before
                  AND (s.id IS NULL OR (m.created_at, m.id) >= (s.created_at, s.id))
                ORDER BY m.created_at, m.id
                """,
        resultSetMapping = "AiModelMessageMapping"
)
@Data
@AllArgsConstructor
@NoArgsConstructor(onConstructor_ = @JsonCreator)
@Builder(toBuilder = true)
public class AiModelMessage {

    private static Logger logger = LoggerFactory.getLogger(AiModelMessage.class);

    @Id
    @JsonIgnore
    private UUID id;

    // dont serialize it directly, combine it with contentParts
    @JsonIgnore
    private String content;
    private String role;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("tool_call_id")
    private String toolCallId;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    private String name;
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("tool_calls")
    private JsonNode toolCalls;

    // this will be used when there are multiple content objects in a message (like image inputs)
    @Transient
    @JsonIgnore
    private List<ContentPart> contentParts = new ArrayList<>();

    /**
     * Normalized reasoning summary; every adapter flattens its own format into this string.
     * WRITE_ONLY so vLLM providers deserialize it for free but nobody receives it back.
     */
    @JsonProperty(value = "reasoning_content", access = JsonProperty.Access.WRITE_ONLY)
    private String reasoningContent;

    /** Opaque provider replay token, stored verbatim and never interpreted here. */
    @JsonIgnore
    private JsonNode reasoningMetadata;

    /** Which adapter produced {@link #reasoningMetadata}; only that one can replay it. */
    @JsonIgnore
    private UUID aiModelId;

    /** Gemini's thought-signature envelope; set from reasoningMetadata just before sending. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    @JsonProperty("extra_content")
    private JsonNode extraContent;

    @JsonIgnore
    private Instant createdAt;

    /**
     * Constructor to handle the named query. Ignore contentParts.
     *
     * @param id
     * @param content
     * @param role
     * @param toolCallId
     * @param name
     * @param toolCalls
     * @param createdAt
     * @param reasoningContent
     * @param reasoningMetadata
     * @param aiModelId
     */
    public AiModelMessage(UUID id, String content, String role, String toolCallId, String name, JsonNode toolCalls, Instant createdAt,
                          String reasoningContent, JsonNode reasoningMetadata, UUID aiModelId) {
        this.id = id;
        this.content = content;
        this.role = role;
        this.toolCallId = toolCallId;
        this.name = name;
        this.toolCalls = toolCalls;
        this.createdAt = createdAt;
        this.reasoningContent = reasoningContent;
        this.reasoningMetadata = reasoningMetadata;
        this.aiModelId = aiModelId;
    }

    /**
     * JSON getter for "content":
     *  - if contentParts is null → plain text
     *  - otherwise → build a new List<ContentPart> that
     *      a) prepends a text part only if none exists,
     *      b) then adds all the others
     */
    @JsonProperty("content")
    public Object getJsonContent() {
        if (contentParts == null || contentParts.isEmpty())  {
            return content;
        }

        List<ContentPart> out = new ArrayList<>(contentParts);

        boolean hasText = out.stream()
                .anyMatch(p -> "text".equals(p.getType()));
        // only add if we actually have a content String and no text part
        if (!hasText && content != null) {
            out.addFirst(ContentPart.builder()
                    .type("text")
                    .text(content)
                    .build());
        }
        if (hasText && content != null) {
            logger.debug("ContentPart with type 'text' exists, while also content field has value.");
        }

        return out;
    }

    /**
     * JSON setter for "content":
     *  - string → text‑only
     *  - array  → map to List<ContentPart>, then pull off at most one "text"
     *     (first one) into ‑content‑ and leave the rest in contentParts.
     */
    @JsonProperty("content")
    public void setJsonContent(JsonNode node) {
        if (node == null || node.isNull()) {
            this.content = null;
            this.contentParts = null;
        }
        else if (node.isTextual()) {
            // simple text
            this.content = node.asText();
            this.contentParts = null;
        }
        else if (node.isArray()) {

            List<ContentPart> all = ObjectMapperUtil.MAPPER
                    .convertValue(node, new TypeReference<List<ContentPart>>() {});


            String firstText = all.stream()
                    .filter(p -> "text".equals(p.getType()) && p.getText() != null)
                    .map(ContentPart::getText)
                    .findFirst()
                    .orElse(null);

            this.content = firstText;
            this.contentParts = all ;

        }
        else {
            throw new IllegalArgumentException(
                    "Unsupported 'content' JSON type: " + node.getNodeType()
            );
        }
    }


}
