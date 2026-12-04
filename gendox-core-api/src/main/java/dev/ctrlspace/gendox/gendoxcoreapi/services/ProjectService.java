package dev.ctrlspace.gendox.gendoxcoreapi.services;

import org.springframework.transaction.annotation.Transactional;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.AgentDefinitionDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.AgentDefinitionConverter;
import org.jspecify.annotations.Nullable;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.ProjectConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ProjectDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ProjectStatisticsDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.ProjectCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.ProjectRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.ProjectPredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.OrganizationRolesConstants;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
public class ProjectService {

    // The project's name becomes the agent's Keycloak username, and Keycloak accepts only letters, digits and + @ . _ - there.
    private static final Pattern UNSUPPORTED_NAME_CHARS = Pattern.compile("[^\\p{L}\\p{N}+@._\\s-]");

    private ProjectRepository projectRepository;
    private ProjectAgentService projectAgentService;
    private ProjectMemberService projectMemberService;
    private UserOrganizationService userOrganizationService;
    private ProjectConverter projectConverter;
    private TypeService typeService;
    private AuditLogsService auditLogsService;
    private SubscriptionValidationService subscriptionValidationService;
    private AgentDefinitionConverter agentDefinitionConverter;


    @Autowired
    public ProjectService(ProjectRepository projectRepository,
                          ProjectAgentService projectAgentService,
                          ProjectConverter projectConverter,
                          ProjectMemberService projectMemberService,
                          UserOrganizationService userOrganizationService,
                          TypeService typeService,
                          AuditLogsService auditLogsService,
                          SubscriptionValidationService subscriptionValidationService,
                          AgentDefinitionConverter agentDefinitionConverter) {
        this.projectRepository = projectRepository;
        this.projectAgentService = projectAgentService;
        this.projectConverter = projectConverter;
        this.projectMemberService = projectMemberService;
        this.userOrganizationService = userOrganizationService;
        this.typeService = typeService;
        this.auditLogsService = auditLogsService;
        this.subscriptionValidationService = subscriptionValidationService;
        this.agentDefinitionConverter = agentDefinitionConverter;
    }

    public Project getProjectById(UUID id) throws GendoxException {
        return projectRepository.findById(id)
                .orElseThrow(() -> new GendoxException("PROJECT_NOT_FOUND", "Project not found with id: " + id, HttpStatus.NOT_FOUND));
    }

    public void validateProjectsBelongToOrganization(Collection<UUID> projectIds, UUID organizationId) throws GendoxException {
        if (projectIds.stream().anyMatch(Objects::isNull)
                || projectRepository.countByIdInAndOrganizationId(projectIds, organizationId) != projectIds.size()) {
            throw new GendoxException("PROJECT_ORGANIZATION_MISMATCH",
                    "All projects must belong to the requested organization", HttpStatus.FORBIDDEN);
        }
    }

    public Page<Project> getAllProjects(ProjectCriteria criteria) throws GendoxException {
        return this.getAllProjects(criteria, PageRequest.of(0, 100));
    }

    public Page<Project> getAllProjects(ProjectCriteria criteria, Pageable pageable) throws GendoxException {
        if (pageable == null) {
            throw new GendoxException("Pageable cannot be null", "pageable.null", HttpStatus.BAD_REQUEST);
        }
        return projectRepository.findAll(ProjectPredicates.build(criteria), pageable);
    }

    /**
     * How many documents and members each active project of an organization has.
     *
     * @param visibleProjectIds the projects to return, those the user can see; null for all of them
     */
    public List<ProjectStatisticsDTO> getProjectStatistics(UUID organizationId, @Nullable Set<String> visibleProjectIds) {
        return projectRepository.findStatisticsByOrganizationId(organizationId).stream()
                .map(row -> new ProjectStatisticsDTO((UUID) row[0], ((Number) row[1]).longValue(), ((Number) row[2]).longValue()))
                .filter(statistics -> visibleProjectIds == null || visibleProjectIds.contains(statistics.getProjectId().toString()))
                .toList();
    }

    private void validateProjectName(String name) throws GendoxException {
        Matcher matcher = UNSUPPORTED_NAME_CHARS.matcher(name == null ? "" : name);
        String found = matcher.results()
                .map(match -> match.group())
                .distinct()
                .collect(Collectors.joining(" "));

        if (!found.isEmpty()) {
            throw new GendoxException("INVALID_PROJECT_NAME",
                    "Project name cannot contain " + found + ". Only letters, numbers, spaces and + @ . _ - are supported.",
                    HttpStatus.BAD_REQUEST);
        }
    }

    public Project createProject(ProjectDTO projectDTO, String creatorUserId) throws Exception {

        Project project = projectConverter.toEntity(projectDTO);

        validateProjectName(project.getName());

        // Check if the organization has reached the maximum number of projects allowed
        if (!subscriptionValidationService.canCreateProjects(project.getOrganizationId())) {
            throw new GendoxException("MAX_PROJECTS_REACHED", "Maximum number of projects reached for this organization", HttpStatus.BAD_REQUEST);
        }


        ProjectAgent projectAgent = projectAgentService.createProjectAgent(project.getProjectAgent());

        project.setActive(true);

        project.setProjectAgent(projectAgent);

        project = projectRepository.save(project);

        // Project agent become user of organization
        userOrganizationService.createUserOrganization(project.getProjectAgent().getUserId(), project.getOrganizationId(), OrganizationRolesConstants.READER);

        // Project Agent become members of the project
        projectMemberService.createProjectMember(project.getProjectAgent().getUserId(), project.getId());

        // Project's Admins & Creator become members of the project
        projectMemberService.addDefaultMembersToTheProject(project, project.getOrganizationId(), creatorUserId);

        return project;

    }


    /**
     * Validates the definition on an unsaved draft before creating the project or its identity-provider account.
     * The same setup checks run again when the definition is applied to the created agent.
     */
    @Transactional(rollbackFor = Exception.class)
    public Project createProject(ProjectDTO projectDTO, AgentDefinitionDTO definition, String creatorUserId) throws Exception {
        Project draft = projectConverter.toEntity(projectDTO);
        ProjectAgent draftAgent = draft.getProjectAgent();
        projectAgentService.populateAgentDefaultValues(draftAgent);
        draftAgent.setAiTools(new ArrayList<>());
        draftAgent.setAgentSkills(new ArrayList<>());
        projectAgentService.applyProjectAgentSetup(agentDefinitionConverter.toEntity(definition, draftAgent), draftAgent);

        Project project = createProject(projectDTO, creatorUserId);
        ProjectAgent agent = project.getProjectAgent();
        // the new agent's lists are not loaded yet
        if (agent.getAiTools() == null) {
            agent.setAiTools(new ArrayList<>());
        }
        if (agent.getAgentSkills() == null) {
            agent.setAgentSkills(new ArrayList<>());
        }
        projectAgentService.updateProjectAgent(agentDefinitionConverter.toEntity(definition, agent));
        return project;
    }


    public Project updateProject(Project project) throws GendoxException {

        project = projectRepository.save(project);

        return project;

    }


    public void deactivateProject(UUID id) throws GendoxException {
        Project project = this.getProjectById(id);

        // Delete other associated data
        projectMemberService.deleteAllProjectMembers(project);
        clearProjectData(project);
        projectRepository.save(project);
        Type deleteProjectType = typeService.getAuditLogTypeByName("DELETE_PROJECT");
        AuditLogs deleteProjectAuditLogs = auditLogsService.createDefaultAuditLogs(deleteProjectType);
        deleteProjectAuditLogs.setOrganizationId(project.getOrganizationId());
        deleteProjectAuditLogs.setProjectId(id);
        auditLogsService.saveAuditLogs(deleteProjectAuditLogs);

    }

    private void clearProjectData(Project project) {
        project.setName("DEACTIVATED");
        project.setDescription(null);
        project.setAutoTraining(null);
        project.setUpdatedAt(null);
        project.setCreatedAt(null);
        project.setCreatedBy(null);
        project.setUpdatedBy(null);
        project.setActive(false);


    }


}




























