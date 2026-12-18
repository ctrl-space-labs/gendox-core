package dev.ctrlspace.gendox.gendoxcoreapi.model;

import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "agent_run", schema = "gendox_core")
@Getter
@NoArgsConstructor
public class AgentRun {
    @Id
    private UUID id;
    private UUID automationId;
    private String eventKey;
    private String status;
    private Instant createdAt;
    private Instant startedAt;
    private UUID threadId;
    private UUID questionId;
}
