package dev.ctrlspace.gendox.gendoxcoreapi.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * A chat turn that waits for the results of CLIENT tool calls, or that failed. The messages stay in the
 * message table; this row only says what the turn waits for and who may answer, or that it failed.
 */
@Entity
@Table(name = "completion_turn", schema = "gendox_core")
@Getter
@Setter
@NoArgsConstructor
public class CompletionTurn {

    public static final String WAITING_FOR_TOOLS = "WAITING_FOR_TOOLS";
    public static final String RESUMED = "RESUMED";
    public static final String CANCELLED = "CANCELLED";
    public static final String FAILED = "FAILED";

    @Id
    private UUID id;
    private UUID threadId;
    private UUID projectId;
    private UUID userMessageId;
    private UUID assistantMessageId;
    private UUID actorId;
    private String sessionHash;
    private String status;

    @JdbcTypeCode(SqlTypes.JSON)
    private List<PendingCall> pendingCalls = new ArrayList<>();

    private int iteration;
    private Instant createdAt;

    // Given once, to the session that sent the message; only its hash is stored
    @Transient
    private String resumeToken;

    /**
     * A call the turn waits for. {@code execution} is CLIENT (the page or app sends the tool's result), ACTION
     * (the page acts on the call after the user allows it) or SERVER (Gendox runs it after the user allows it);
     * {@code requiresApproval} tells the page to ask the user first. Both null means CLIENT, without asking.
     * {@code approved} marks a SERVER call the user allowed; it runs when the turn resumes.
     */
    public record PendingCall(String id, UUID messageId, String name, String arguments, String execution,
                              Boolean requiresApproval, Boolean approved) {

        public static final String SERVER = "SERVER";

        public PendingCall(String id, UUID messageId, String name, String arguments, String execution,
                           Boolean requiresApproval) {
            this(id, messageId, name, arguments, execution, requiresApproval, null);
        }

        public boolean runsOnServer() {
            return SERVER.equals(execution);
        }

        public boolean isApproved() {
            return Boolean.TRUE.equals(approved);
        }

        public PendingCall withApproved() {
            return new PendingCall(id, messageId, name, arguments, execution, requiresApproval, true);
        }
    }
}
