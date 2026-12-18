package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AgentAutomation;
import dev.ctrlspace.gendox.gendoxcoreapi.model.CompletionTurn;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Organization;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AgentRunRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.AutomationService.Work;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.UserNamesConstants;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class AutomationWorkerTest {
    private final AgentRunRepository runs = mock(AgentRunRepository.class);
    private final AutomationRepository automations = mock(AutomationRepository.class);
    private final OrganizationRepository organizations = mock(OrganizationRepository.class);
    private final ProjectService projects = mock(ProjectService.class);
    private final UserService users = mock(UserService.class);
    private final SecurityUtils security = mock(SecurityUtils.class);
    private final MessageService messages = mock(MessageService.class);
    private final CompletionService completions = mock(CompletionService.class);
    private final SubscriptionValidationService subscriptions = mock(SubscriptionValidationService.class);
    private final AutomationAccessService access = new AutomationAccessService(automations, organizations, users, projects, security);
    private final AutomationWorker worker = new AutomationWorker(null, runs, access, subscriptions, messages, completions, null);
    private final AgentAutomation automation = new AgentAutomation();
    private final Work work = new Work(UUID.randomUUID(), automation);
    private final Project project = new Project();
    private final Organization organization = new Organization();
    private final Type role = new Type();

    @BeforeEach
    void setup() throws Exception {
        automation.setOwnerId(UUID.randomUUID());
        automation.setOrganizationId(UUID.randomUUID());
        automation.setProjectId(UUID.randomUUID());
        project.setActive(true);
        project.setId(automation.getProjectId());
        project.setOrganizationId(automation.getOrganizationId());
        organization.setActive(true);
        role.setName(UserNamesConstants.GENDOX_USER);
        var owner = UserProfile.builder().id(automation.getOwnerId().toString()).globalUserRoleType(role).build();
        when(users.getUserProfileByUserId(automation.getOwnerId())).thenReturn(owner);
        when(projects.getProjectById(automation.getProjectId())).thenReturn(project);
        when(organizations.findById(automation.getOrganizationId())).thenReturn(Optional.of(organization));
        when(security.hasAuthority(eq(owner), anyString(), any())).thenReturn(true);
    }

    private void assertDenied() {
        var previous = SecurityContextHolder.getContext();
        worker.execute(work);
        verify(runs).finish(work.runId(), "ACCESS_DENIED");
        verifyNoInteractions(subscriptions, messages, completions);
        assertSame(previous, SecurityContextHolder.getContext());
    }

    @Test
    void losingProjectAccessPreventsAnyWork() {
        when(security.hasAuthority(any(), eq("OP_UPDATE_PROJECT"), any())).thenReturn(false);
        assertDenied();
    }

    @Test
    void aProjectFromAnotherOrganizationCannotRun() {
        project.setOrganizationId(UUID.randomUUID());
        assertDenied();
    }

    @Test
    void anotherProjectInTheSameOrganizationCannotRun() {
        project.setId(UUID.randomUUID());
        assertDenied();
    }

    @Test
    void aLegacyUserInAnOrganizationWithoutADeactivationFlagCanRun() throws Exception {
        role.setName("ROLE_USER");
        organization.setActive(null);
        assertSame(project, access.requireAccess(automation).project());
    }

    @Test
    void inactiveOrganizationCannotRun() {
        organization.setActive(false);
        assertDenied();
    }

    @Test
    void anApiKeyCannotBecomeAnAutomationOwner() {
        role.setName(UserNamesConstants.GENDOX_API_KEY);
        assertDenied();
    }

    @Test
    void scheduledApprovalRequiresTheSamePersonAndCurrentAccess() throws Exception {
        var turn = new CompletionTurn();
        turn.setProjectId(project.getId());
        turn.setUserMessageId(UUID.randomUUID());
        when(automations.findByQuestionId(turn.getUserMessageId())).thenReturn(Optional.of(automation));
        when(security.getUserId()).thenReturn(automation.getOwnerId());
        when(security.isSignedInPerson()).thenReturn(true);
        access.requireAccessToScheduledTurn(turn);
        when(security.getUserId()).thenReturn(UUID.randomUUID());
        assertThrows(GendoxException.class, () -> access.requireAccessToScheduledTurn(turn));
        when(security.getUserId()).thenReturn(automation.getOwnerId());
        when(security.hasAuthority(any(), eq("OP_READ_DOCUMENT"), any())).thenReturn(false);
        assertThrows(GendoxException.class, () -> access.requireAccessToScheduledTurn(turn));
    }
}
