package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentAutomation;
import dev.ctrlspace.gendox.gendoxcoreapi.model.CompletionTurn;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.AccessCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Set;

@Service
@RequiredArgsConstructor
public class AutomationAccessService {
    record RunAccess(UserProfile owner, Project project) {}

    private final AutomationRepository automations;
    private final OrganizationRepository organizations;
    private final UserService users;
    private final ProjectService projects;
    private final SecurityUtils security;

    // Always use the current membership, including when a waiting turn is continued days later.
    RunAccess requireAccess(AgentAutomation automation) throws GendoxException {
        var owner = users.getUserProfileByUserId(automation.getOwnerId());
        var project = projects.getProjectById(automation.getProjectId());
        var criteria = AccessCriteria.builder().projectIds(Set.of(automation.getProjectId().toString())).build();
        if (!automation.getOwnerId().toString().equals(owner.getId())
                || owner.getGlobalUserRoleType() == null || !SecurityUtils.isPerson(owner)
                || !automation.getProjectId().equals(project.getId())
                || !automation.getOrganizationId().equals(project.getOrganizationId())
                || !Boolean.TRUE.equals(project.getActive())
                || !organizations.findById(automation.getOrganizationId()).map(o -> !Boolean.FALSE.equals(o.getActive())).orElse(false)
                || !security.hasAuthority(owner, "OP_UPDATE_PROJECT", criteria)
                || !security.hasAuthority(owner, "OP_READ_DOCUMENT", criteria)) {
            throw denied();
        }
        return new RunAccess(owner, project);
    }

    void requireAccessToScheduledTurn(CompletionTurn turn) throws GendoxException {
        var scheduled = automations.findByQuestionId(turn.getUserMessageId());
        if (scheduled.isEmpty()) return;
        var automation = scheduled.get();
        if (!security.isSignedInPerson() || !automation.getOwnerId().equals(security.getUserId())
                || !automation.getProjectId().equals(turn.getProjectId())) {
            throw denied();
        }
        requireAccess(automation);
    }

    private static GendoxException denied() {
        return new GendoxException("AUTOMATION_ACCESS_DENIED", "Automation access denied", HttpStatus.FORBIDDEN);
    }
}
