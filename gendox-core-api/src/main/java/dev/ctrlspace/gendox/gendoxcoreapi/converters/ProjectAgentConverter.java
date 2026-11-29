package dev.ctrlspace.gendox.gendoxcoreapi.converters;

import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ProjectAgentDTO;
import org.springframework.stereotype.Component;

@Component
public class ProjectAgentConverter implements GendoxConverter<ProjectAgent, ProjectAgentDTO> {
    @Override
    public ProjectAgentDTO toDTO(ProjectAgent projectAgent) {
        ProjectAgentDTO projectAgentDTO = new ProjectAgentDTO();

        projectAgentDTO.setId(projectAgent.getId());
        projectAgentDTO.setUserId(projectAgent.getUserId());
        projectAgentDTO.setSemanticSearchModel(projectAgent.getSemanticSearchModel());
        projectAgentDTO.setCompletionModel(projectAgent.getCompletionModel());
        projectAgentDTO.setDecisionModel(projectAgent.getDecisionModel());
        projectAgentDTO.setAgentName(projectAgent.getAgentName());
        projectAgentDTO.setAgentBehavior(projectAgent.getAgentBehavior());
        projectAgentDTO.setPrivateAgent(projectAgent.getPrivateAgent());
        projectAgentDTO.setCreateAt(projectAgent.getCreatedAt());
        projectAgentDTO.setUpdateAt(projectAgent.getUpdatedAt());
        projectAgentDTO.setCreatedBy(projectAgent.getCreatedBy());
        projectAgentDTO.setUpdatedBy(projectAgent.getUpdatedBy());
        projectAgentDTO.setDocumentSplitterType(projectAgent.getDocumentSplitterType());
        projectAgentDTO.setMaxToken(projectAgent.getMaxToken());
        projectAgentDTO.setReasoningEffort(projectAgent.getReasoningEffort());
        projectAgentDTO.setTemperature(projectAgent.getTemperature());
        projectAgentDTO.setTopP(projectAgent.getTopP());
        projectAgentDTO.setModerationCheck(projectAgent.getModerationCheck());
        projectAgentDTO.setModerationModel(projectAgent.getModerationModel());
        projectAgentDTO.setAgentVcJwt(projectAgent.getAgentVcJwt());
        projectAgentDTO.setOrganizationDid(projectAgent.getOrganizationDid());
        projectAgentDTO.setMaxSearchLimit(projectAgent.getMaxSearchLimit());
        projectAgentDTO.setMaxCompletionLimit(projectAgent.getMaxCompletionLimit());

        if (projectAgent.getRerankEnable() != null) {
            projectAgentDTO.setRerankEnable(projectAgent.getRerankEnable());
        }

        if (projectAgent.getRerankModel() != null) {
            projectAgentDTO.setRerankModel(projectAgent.getRerankModel());
        }

        if (projectAgent.getAdvancedSearchMode() != null) {
            projectAgentDTO.setAdvancedSearchMode(projectAgent.getAdvancedSearchMode());
        }

        projectAgentDTO.setChatSettings(projectAgent.getChatSettings());

        if (projectAgent.getAutoDigitization() != null) {
            projectAgentDTO.setAutoDigitization(projectAgent.getAutoDigitization());
        }

        projectAgentDTO.setWebSearchEnabled(projectAgent.getWebSearchEnabled());
        projectAgentDTO.setWebSearchProvider(projectAgent.getWebSearchProvider());

        projectAgentDTO.setAiTools(projectAgent.getAiTools());
        projectAgentDTO.setAgentSkills(projectAgent.getAgentSkills());


        return projectAgentDTO;
    }

    @Override
    public ProjectAgent toEntity(ProjectAgentDTO projectAgentDTO) {
        ProjectAgent projectAgent = new ProjectAgent();

        projectAgent.setId(projectAgentDTO.getId());
        projectAgent.setUserId(projectAgentDTO.getUserId());
        projectAgent.setSemanticSearchModel(projectAgentDTO.getSemanticSearchModel());
        projectAgent.setCompletionModel(projectAgentDTO.getCompletionModel());
        projectAgent.setDecisionModel(projectAgentDTO.getDecisionModel());
        projectAgent.setAgentName(projectAgentDTO.getAgentName());
        projectAgent.setAgentBehavior(projectAgentDTO.getAgentBehavior());
        projectAgent.setPrivateAgent(projectAgentDTO.getPrivateAgent());
        projectAgent.setCreatedAt(projectAgentDTO.getCreateAt());
        projectAgent.setUpdatedAt(projectAgentDTO.getUpdateAt());
        projectAgent.setCreatedBy(projectAgentDTO.getCreatedBy());
        projectAgent.setUpdatedBy(projectAgentDTO.getUpdatedBy());
        projectAgent.setDocumentSplitterType(projectAgentDTO.getDocumentSplitterType());
        projectAgent.setMaxToken(projectAgentDTO.getMaxToken());
        projectAgent.setReasoningEffort(projectAgentDTO.getReasoningEffort());
        projectAgent.setTemperature(projectAgentDTO.getTemperature());
        projectAgent.setTopP(projectAgentDTO.getTopP());
        projectAgent.setModerationCheck(projectAgentDTO.getModerationCheck());
        projectAgent.setModerationModel(projectAgentDTO.getModerationModel());
        projectAgent.setAgentVcJwt(projectAgentDTO.getAgentVcJwt());
        projectAgent.setOrganizationDid(projectAgentDTO.getOrganizationDid());
        projectAgent.setMaxSearchLimit(projectAgentDTO.getMaxSearchLimit());
        projectAgent.setMaxCompletionLimit(projectAgentDTO.getMaxCompletionLimit());

        if (projectAgentDTO.getRerankEnable() != null) {
            projectAgent.setRerankEnable(projectAgentDTO.getRerankEnable());
        }

        if (projectAgentDTO.getRerankModel() != null) {
            projectAgent.setRerankModel(projectAgentDTO.getRerankModel());
        }

        if (projectAgentDTO.getAdvancedSearchMode() != null) {
            projectAgent.setAdvancedSearchMode(projectAgentDTO.getAdvancedSearchMode());
        }

        projectAgent.setChatSettings(projectAgentDTO.getChatSettings());

        if (projectAgentDTO.getAutoDigitization() != null) {
            projectAgent.setAutoDigitization(projectAgentDTO.getAutoDigitization());
        }

        projectAgent.setWebSearchEnabled(projectAgentDTO.getWebSearchEnabled());
        projectAgent.setWebSearchProvider(projectAgentDTO.getWebSearchProvider());

        projectAgent.setAiTools(projectAgentDTO.getAiTools());
        projectAgent.setAgentSkills(projectAgentDTO.getAgentSkills());

        return projectAgent;
    }
}





















