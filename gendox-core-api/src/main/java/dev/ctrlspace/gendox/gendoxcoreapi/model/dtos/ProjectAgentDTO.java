package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos;

import com.fasterxml.jackson.annotation.JsonCreator;


import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentSkill;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ChatSettings;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@Data
@AllArgsConstructor
@NoArgsConstructor(onConstructor_ = @JsonCreator)
@Builder(toBuilder = true)
public class ProjectAgentDTO {

    private UUID id;
    private UUID userId;
    private AiModel semanticSearchModel;
    private AiModel completionModel;
    private AiModel decisionModel;
    private String agentName;
    private String agentBehavior;
    private Boolean privateAgent;
    private Instant createAt;
    private Instant updateAt;
    private UUID createdBy;
    private UUID updatedBy;
    private Type documentSplitterType;
    private UUID sectionTemplateId;
    private Long maxToken;
    private String reasoningEffort;
    private Double temperature;
    private Double topP;
    private Boolean moderationCheck;
    private AiModel moderationModel;
    private String agentVcJwt;
    private String organizationDid;
    private Long maxSearchLimit;
    private Long maxCompletionLimit;
    private Boolean rerankEnable;
    private AiModel rerankModel;
    private String advancedSearchMode;
    private Boolean autoDigitization;
    private Boolean webSearchEnabled;
    private String webSearchProvider;
    private ChatSettings chatSettings;
    private List<AiTools> aiTools = new ArrayList<>();
    // null means "leave the agent's skills as they are", so clients that don't know about skills can't wipe them
    private List<AgentSkill> agentSkills;



}
