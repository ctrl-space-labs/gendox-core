package dev.ctrlspace.gendox.gendoxcoreapi.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.time.Instant;
import java.util.UUID;

@Entity
@Table(name = "agent_automation", schema = "gendox_core")
@Getter
@Setter
@NoArgsConstructor
public class AgentAutomation {
    @Id
    @GeneratedValue(strategy = GenerationType.UUID)
    private UUID id;
    private UUID organizationId;
    private UUID projectId;
    private UUID ownerId;
    private String name;
    private String prompt;
    private String cron;
    private Instant nextRun;
    private boolean enabled = true;
    @JsonIgnore
    private boolean retired;
}
