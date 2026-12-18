package dev.ctrlspace.gendox.gendoxcoreapi.controller;

import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.connections.AgentConnectionService;

import org.springframework.http.HttpHeaders;
import tools.jackson.core.JacksonException;
import dev.ctrlspace.gendox.authentication.GendoxAuthenticationToken;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.AgentDefinitionConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.ProjectConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.ProjectMemberConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.OrganizationUserDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.ProjectOrganizationDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.ProjectCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.ProjectMemberCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.request.ProjectAgentVPOfferRequest;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.UserCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AiModelRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.*;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.JWTUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.AiModelConstants;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.UserNamesConstants;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import kotlinx.serialization.json.JsonElement;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.util.*;

@RestController
public class ProjectController {

    Logger logger = LoggerFactory.getLogger(ProjectController.class);

    private ProjectService projectService;
    private ProjectConverter projectConverter;
    private ProjectMemberService projectMemberService;
    private ProjectMemberConverter projectMemberConverter;
    private ProjectAgentService projectAgentService;
    private SecurityUtils securityUtils;

    private UserService userService;
    private final AgentDefinitionConverter agentDefinitionConverter;
    private final AgentConnectionService connections;


    @Autowired
    public ProjectController(ProjectService projectService,
                             ProjectConverter projectConverter,
                             ProjectMemberService projectMemberService,
                             ProjectMemberConverter projectMemberConverter,
                             ProjectAgentService projectAgentService,
                             SecurityUtils securityUtils,
                             UserService userService,
                             AgentDefinitionConverter agentDefinitionConverter, AgentConnectionService connections) {
        this.connections = connections;
        this.projectService = projectService;
        this.projectConverter = projectConverter;
        this.projectMemberService = projectMemberService;
        this.projectMemberConverter = projectMemberConverter;
        this.projectAgentService = projectAgentService;
        this.agentDefinitionConverter = agentDefinitionConverter;
        this.securityUtils = securityUtils;
        this.userService = userService;
    }


    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedProjectIdFromPathVariable')")
    @GetMapping("organizations/{organizationId}/projects/{projectId}")
    @Operation(summary = "Get project by ID",
            description = "Retrieve project details by its unique ID. The user must have the appropriate permissions to access this project.")

    public Project getProjectById(@PathVariable UUID projectId) throws GendoxException {
        return projectService.getProjectById(projectId);
    }


    // If the request isAnonymous, the API will return only the public projects.
    // Otherwise the hasAuthority will validate the requested params.
    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedOrgIdFromPathVariable') " +
            "|| @securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedProjectsFromRequestParams') " +
            "|| isAnonymous()")
    @GetMapping("organizations/{organizationId}/projects")
    @Operation(summary = "Get all projects",
            description = "Retrieve a list of all projects based on the provided criteria. The user must have the necessary permissions to access these projects.")

    public Page<Project> getAllProjects(@Valid ProjectCriteria criteria, @PathVariable("organizationId") String organizationId, Pageable pageable, Authentication authentication) throws GendoxException {
        // override requested org id with the path variable
        criteria.setOrganizationId(organizationId);
        criteria.setIsActive(true);
        // if it is anonymous, gets only the public projects
        if (!(authentication instanceof GendoxAuthenticationToken)) {
            criteria.setPrivateProjectAgent(false);
        }

        if (pageable == null) {
            pageable = PageRequest.of(0, 100);
        }
        if (pageable.getPageSize() > 100) {
            throw new GendoxException("MAX_PAGE_SIZE_EXCEED", "Page size can't be more than 100", HttpStatus.BAD_REQUEST);
        }

        // make sure that only the projects that the user has access to, are returned
        Set<String> visibleIds = visibleProjectIds(organizationId, authentication);
        if (visibleIds != null) {
            List<String> requested = criteria.getProjectIdIn();
            criteria.setProjectIdIn(visibleIds.stream()
                    .filter(id -> requested == null || requested.isEmpty() || requested.contains(id)).toList());
            if (criteria.getProjectIdIn().isEmpty()) return Page.empty(pageable);
        }

        return projectService.getAllProjects(criteria, pageable);
    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedOrgIdFromPathVariable')")
    @GetMapping("organizations/{organizationId}/projects/statistics")
    @Operation(summary = "Get the statistics of the organization's projects",
            description = "How many documents and members each project the user can see has. Members don't count the agents' own users.")
    public List<ProjectStatisticsDTO> getProjectStatistics(@PathVariable("organizationId") String organizationId,
                                                           Authentication authentication) throws GendoxException {
        return projectService.getProjectStatistics(UUID.fromString(organizationId), visibleProjectIds(organizationId, authentication));
    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedProjectIdFromPathVariable')")
    @GetMapping(value = "organizations/{organizationId}/projects/{projectId}/definition", produces = MediaType.APPLICATION_JSON_VALUE)
    @Operation(summary = "Export the agent's definition as JSON",
            description = "The agent's setup, not its content: instructions, models by name, settings, chat settings, tools and skills. " +
                    "Send Accept: application/yaml for YAML.")
    public AgentDefinitionDTO getAgentDefinition(@PathVariable UUID projectId) throws GendoxException {
        return agentDefinitionConverter.toDTO(projectService.getProjectById(projectId));
    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedProjectIdFromPathVariable')")
    @GetMapping(value = "organizations/{organizationId}/projects/{projectId}/definition", produces = AgentDefinitionConverter.APPLICATION_YAML)
    @Operation(summary = "Export the agent's definition as YAML",
            description = "The same definition as the JSON one, as YAML.")
    public ResponseEntity<String> getAgentDefinitionYaml(@PathVariable UUID projectId) throws GendoxException, JacksonException {
        AgentDefinitionDTO definition = agentDefinitionConverter.toDTO(projectService.getProjectById(projectId));
        return ResponseEntity.ok()
                .contentType(new MediaType("application", "yaml", StandardCharsets.UTF_8))
                .body(agentDefinitionConverter.toYaml(definition));
    }


    @PreAuthorize("@securityUtils.hasAuthority('OP_CREATE_PROJECT', 'getRequestedOrgIdFromPathVariable')")
    @PostMapping(value = "organizations/{organizationId}/projects/definition",
            consumes = {MediaType.APPLICATION_JSON_VALUE, AgentDefinitionConverter.APPLICATION_YAML})
    @ResponseStatus(value = HttpStatus.CREATED)
    @Operation(summary = "Create an agent from a definition file",
            description = "A new agent with the setup of a definition file, as the export writes it, in JSON or YAML by the " +
                    "Content-Type. Models are found by their Gendox name. Documents, threads and members are not part of it.")
    public Project createProjectFromDefinition(@PathVariable UUID organizationId,
                                               @RequestHeader(HttpHeaders.CONTENT_TYPE) String contentType,
                                               @RequestBody String body) throws Exception {
        AgentDefinitionDTO definition = agentDefinitionConverter.read(body, contentType);
        ProjectDTO projectDTO = ProjectDTO.builder()
                .organizationId(organizationId)
                .name(definition.getName())
                .description(definition.getDescription())
                .autoTraining(definition.getSettings() != null ? definition.getSettings().getAutoTraining() : null)
                .projectAgent(new ProjectAgentDTO())
                .build();

        String creatorUserId = ((UserProfile) SecurityContextHolder.getContext().getAuthentication().getPrincipal()).getId();
        userService.evictUserProfileByUniqueIdentifier(securityUtils.getUserIdentifier());
        return projectService.createProject(projectDTO, definition, creatorUserId);
    }


    @PreAuthorize("@securityUtils.hasAuthority('OP_CREATE_PROJECT', 'getRequestedOrgIdFromPathVariable')")
    @PostMapping(value = "organizations/{organizationId}/projects", consumes = {"application/json"})
    @ResponseStatus(value = HttpStatus.CREATED)
    @Operation(summary = "Create a new project",
            description = "Create a new project for the organization. " +
                    "The user must have the necessary permissions to create projects for the organization. " +
                    "This endpoint accepts a JSON payload describing the project details.")
    public Project createProject(@PathVariable UUID organizationId, @Valid @RequestBody ProjectDTO projectDTO) throws Exception {

        if (projectDTO.getId() != null) {
            throw new GendoxException("PROJECT_ID_MUST_BE_NULL", "Project id is not null", HttpStatus.BAD_REQUEST);
        }

        if (!organizationId.equals(projectDTO.getOrganizationId())) {
            throw new GendoxException("ORGANIZATION_ID_MISMATCH", "Organization ID in path and Organization ID in body are not the same", HttpStatus.BAD_REQUEST);
        }

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        String creatorUserId = ((UserProfile) authentication.getPrincipal()).getId();
        userService.evictUserProfileByUniqueIdentifier(securityUtils.getUserIdentifier());

        Project project = projectService.createProject(projectDTO, creatorUserId);

        return project;
    }


    @PreAuthorize("@securityUtils.hasAuthority('OP_UPDATE_PROJECT', 'getRequestedProjectIdFromPathVariable')")
    @Operation(summary = "Update a project by id",
            //as technical writer add description by the above and below TODOs
            description = """
                    Update a project by id. The user has to be member of the project and had permission to update the project.
                    The organization id can't be changed once the project has been created.
                    Project agents will be updated in this endpoint.
                    Project members will be updated to the /projects/{id}/members endpoint (Get all by project id, add user, remove user)
                    """)
    @PutMapping("organizations/{organizationId}/projects/{projectId}")
    public Project updateProject(@PathVariable UUID projectId, @PathVariable UUID organizationId, @RequestBody ProjectDTO projectDTO) throws GendoxException {

        Project project = new Project();
        project = projectConverter.toEntity(projectDTO);


        if (!projectId.equals(projectDTO.getId())) {
            throw new GendoxException("PROJECT_ID_MISMATCH", "ID in path and ID in body are not the same", HttpStatus.BAD_REQUEST);
        }

        if (!organizationId.equals(projectDTO.getOrganizationId())) {
            throw new GendoxException("ORGANIZATION_ID_MISMATCH", "Organization ID in path and Organization ID in body are not the same", HttpStatus.BAD_REQUEST);
        }

        UUID updatedprojectId = project.getId();
        Project existingProject = this.getProjectById(updatedprojectId);

        if (!existingProject.getProjectAgent().getId().equals(project.getProjectAgent().getId())) {
            throw new GendoxException("PROJECT_AGENT_ID_MISMATCH", "Agent ID in body is not the agent of the project", HttpStatus.BAD_REQUEST);
        }

        // Update the properties of the existingProject with the values from the updated project
        existingProject.setName(project.getName());
        existingProject.setDescription(project.getDescription());
        existingProject.setProjectAgent(projectAgentService.updateProjectAgent(project.getProjectAgent()));
        existingProject.setAutoTraining(project.getAutoTraining());
        project = projectService.updateProject(existingProject);
        userService.evictUserProfileByUniqueIdentifier(securityUtils.getUserIdentifier());

        return project;

    }


    @PreAuthorize("@securityUtils.hasAuthority('OP_DELETE_PROJECT', 'getRequestedProjectIdFromPathVariable')")
    @PutMapping("organizations/{organizationId}/projects/{projectId}/deactivate")
    @Operation(summary = "Deactivate project by ID",
            description = "Deactivate a project by its unique ID. To perform this operation, " +
                    "the user must have the necessary permissions to delete the specified project.")
    public void deactivateProjectById(@PathVariable UUID projectId) throws Exception {

        try {
            projectService.deactivateProject(projectId);
            Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
            userService.evictUserProfileByUniqueIdentifier(securityUtils.getUserIdentifier());
        } catch (Exception ex) {
            logger.error("Error occurred while evicting user profile cache: {}", ex.getMessage(), ex);
        }
    }


    // TODO validate that the role level is not higher than the user's role level for this project
    @PreAuthorize("@securityUtils.hasAuthority('OP_READ_DOCUMENT', 'getRequestedProjectIdFromPathVariable')")
    @GetMapping(value = "organizations/{organizationId}/projects/{projectId}/users")
    @Operation(summary = "Get all project members",
            description = "Retrieve a list of all members associated with a project by its unique ID. " +
                    "The user must have the necessary permissions to access these project members. Additionally, " +
                    "the system should validate that the requesting user has the required permissions " +
                    "and that the role level is appropriate for accessing the project members.")
    public List<ProjectMember> getAllProjectMembers(@PathVariable UUID projectId, Authentication authentication, Pageable pageable) throws GendoxException {
        if (pageable == null) {
            pageable = PageRequest.of(0, 100);
        }
        if (pageable.getPageSize() > 100) {
            throw new GendoxException("MAX_PAGE_SIZE_EXCEED", "Page size can't be more than 100", HttpStatus.BAD_REQUEST);
        }

        //run code to get the user from the database
        List<ProjectMember> projectUsers = projectMemberService.getAll(ProjectMemberCriteria
                .builder()
                .projectId(projectId.toString())
                .build());


        return projectUsers;
    }

    // didn't work
    @PreAuthorize("@securityUtils.hasAuthority('OP_ADD_PROJECT_MEMBERS', 'getRequestedProjectIdFromPathVariable')")
    @PostMapping(value = "organizations/{organizationId}/projects/{projectId}/users", consumes = {"application/json"})
    @ResponseStatus(value = HttpStatus.CREATED)
    @Operation(summary = "Add a member to a project",
            description = "Add a new member to a project by specifying the project ID. The user must have the necessary permissions to add members to this project.")
    public ProjectMember addMemberToProject(@PathVariable UUID organizationId, @PathVariable UUID projectId,
            @RequestBody ProjectMemberDTO projectMemberDTO, @RequestParam(required = false) String connectionReview) throws Exception {
        connections.requireMemberAccessReview(organizationId, projectId, connectionReview);

        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        User invitedUser = userService.getById(projectMemberDTO.getUser().getId());
        userService.evictUserProfileByUniqueIdentifier(userService.getUserIdentifier(invitedUser));

        ProjectMember projectMember = projectMemberConverter.toEntity(projectMemberDTO);
        projectMember = projectMemberService.createProjectMember(projectMember.getUser().getId(), projectId);

        return projectMember;

    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_ADD_PROJECT_MEMBERS', 'getRequestedProjectIdFromPathVariable')")
    @PostMapping(value = "organizations/{organizationId}/projects/{projectId}/users/{userId}")
    @Operation(summary = "Add a member to a project",
            description = "Add a new member to a project by specifying both the project ID and the user ID. " +
                    "The user must have the necessary permissions to add members to this project. " +
                    "This method handles the addition of a user as a member to a project and returns the created ProjectMember entity.")
    public ProjectMember addMemberToProject(@PathVariable UUID organizationId, @PathVariable UUID projectId,
            @PathVariable UUID userId, @RequestParam(required = false) String connectionReview) throws Exception {
        connections.requireMemberAccessReview(organizationId, projectId, connectionReview);

        GendoxAuthenticationToken authentication = (GendoxAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        User invitedUser = userService.getById(userId);
        userService.evictUserProfileByUniqueIdentifier(userService.getUserIdentifier(invitedUser));

        ProjectMember projectMember = projectMemberService.createProjectMember(userId, projectId);

        return projectMember;


    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_ADD_PROJECT_MEMBERS', 'getRequestedProjectIdFromPathVariable')")
    @PostMapping(value = "organizations/{organizationId}/projects/{projectId}/members")
    @Operation(summary = "Add members to a project",
            description = "Add new members to a project by specifying both the project ID and users ID. " +
                    "The user must have the necessary permissions to add members to this project. " +
                    "This method handles the addition of a user as a member to a project and returns the created ProjectMember entity.")
    public List<ProjectMember> addMembersToProject(@PathVariable UUID organizationId, @PathVariable UUID projectId,
            @RequestBody List<UUID> userIds, @RequestParam(required = false) String connectionReview) throws Exception {
        connections.requireMemberAccessReview(organizationId, projectId, connectionReview);

        if (userIds.size() > 1000) {
            throw new GendoxException("MAX_USERS_EXCEED", "Number of users can't be more than 1000", HttpStatus.BAD_REQUEST);
        }

        List<ProjectMember> projectMembers = new ArrayList<>();
        GendoxAuthenticationToken authentication = (GendoxAuthenticationToken) SecurityContextHolder.getContext().getAuthentication();

        Pageable pageable = PageRequest.of(0, userIds.size());
        Page<User> invitedUsers = userService.getAllUsers(UserCriteria
                        .builder()
                        .usersIds(userIds)
                        .build(),
                pageable);
        invitedUsers.forEach(invitedUser -> {
            userService.evictUserProfileByUniqueIdentifier(userService.getUserIdentifier(invitedUser));
        });
        projectMembers = projectMemberService.createProjectMembers(projectId, userIds);

        return projectMembers;
    }

    @PreAuthorize("@securityUtils.hasAuthority('OP_REMOVE_PROJECT_MEMBERS', 'getRequestedProjectIdFromPathVariable')")
    @DeleteMapping("organizations/{organizationId}/projects/{projectId}/users/{userId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Remove a member from a project",
            description = "Remove a member from a project by specifying both the project ID and the user ID. " +
                    "The user must have the necessary permissions to remove members from this project.")
    public void removeMemberFromProject(@PathVariable UUID projectId, @PathVariable UUID userId) throws Exception {
        ProjectAgent projectAgent = projectAgentService.getAgentByProjectId(projectId);
        if (projectAgent.getUserId().equals(userId)) {
            throw new GendoxException("CANT_REMOVE_PROJECT_AGENT", "You can't remove the project agent from the project", HttpStatus.BAD_REQUEST);
        }
        User invitedUser = userService.getById(userId);
        userService.evictUserProfileByUniqueIdentifier(userService.getUserIdentifier(invitedUser));

        projectMemberService.removeMemberFromProject(projectId, userId);
    }


    @PreAuthorize("@securityUtils.hasAuthority('OP_UPDATE_PROJECT', 'getRequestedProjectIdFromPathVariable')")
    @PostMapping("projects/{projectId}/agents-vp-offer/{agentId}")
    @Operation(summary = "Create project agent verifiable presentation offer",
            description = "Create a verifiable presentation offer for the project agent. " +
                    "The user must have the necessary permissions to create a verifiable presentation offer for the project agent.")
    public ProjectAgentVPCredential createProjectAgentVerifiablePresentationOffer(@PathVariable UUID projectId,
                                                                                  @PathVariable UUID agentId,
                                                                                  @RequestBody ProjectAgentVPOfferRequest projectAgentVPOfferRequest) throws Exception {
        ProjectAgent projectAgent = projectAgentService.getAgentById(agentId);
        if (!projectAgent.getProject().getId().equals(projectId)) {
            throw new GendoxException("INVALID_PROJECT", "Agent does not belong to the specified project", HttpStatus.BAD_REQUEST);
        }
        ProjectAgentVPCredential projectAgentVPCredential = new ProjectAgentVPCredential();

        Object agentVpJwt = projectAgentService.createVerifiablePresentation(projectAgent, projectAgentVPOfferRequest.getSubjectKey(),
                projectAgentVPOfferRequest.getSubjectDid());

        projectAgentVPCredential.setAgentId(projectAgent.getId().toString());
        projectAgentVPCredential.setAgentVpJwt(agentVpJwt.toString());

        return projectAgentVPCredential;
    }


    /**
     * The ids of the organization's projects the signed-in user is a member of, or null when nothing narrows them
     * (a super admin, an API key, an anonymous caller).
     */
    private Set<String> visibleProjectIds(String organizationId, Authentication authentication) throws GendoxException {
        if (!securityUtils.isUser()) {
            return null;
        }
        UserProfile userProfile = (UserProfile) authentication.getPrincipal();
        OrganizationUserDTO organizationUserDTO = userProfile.getOrganizations().stream()
                .filter(org -> org.getId().equals(organizationId))
                .findFirst()
                .orElseThrow(() -> new GendoxException("ORGANIZATION_NOT_FOUND", "Organization not found", HttpStatus.NOT_FOUND));
        return organizationUserDTO.getProjects().stream()
                .map(ProjectOrganizationDTO::getId)
                .collect(java.util.stream.Collectors.toSet());
    }


}














