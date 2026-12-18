package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.model.Organization;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.authentication.UserProfile;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository.Automation;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository.Work;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import org.junit.jupiter.api.Test;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AutomationWorkerTest {
    @Mock AutomationRepository runs;
    @Mock OrganizationRepository organizations;
    @Mock ProjectService projects;
    @Mock UserService users;
    @Mock SecurityUtils security;
    @Mock MessageService messages;
    @Mock CompletionService completions;
    @Mock SubscriptionValidationService subscriptions;
    @InjectMocks AutomationWorker worker;

    @Test
    void losingProjectAccessPreventsAnyWork() throws Exception {
        var a = new Automation(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(),
                "Morning", "Brief me", null, "UTC", null, true);
        var work = new Work(UUID.randomUUID(), a);
        var project = new Project();
        project.setActive(true);
        project.setOrganizationId(a.organizationId());
        project.setProjectAgent(new ProjectAgent());
        var owner = UserProfile.builder().id(a.ownerId().toString()).build();
        when(users.getUserProfileByUserId(a.ownerId())).thenReturn(owner);
        when(projects.getProjectById(a.projectId())).thenReturn(project);
        when(organizations.findById(a.organizationId())).thenReturn(Optional.of(new Organization()));
        var previous = SecurityContextHolder.getContext();
        worker.execute(work);
        verify(security).hasAuthority(eq(owner), eq("OP_UPDATE_PROJECT"), any());
        verify(runs).finish(work.runId(), "ACCESS_DENIED");
        verifyNoInteractions(subscriptions, messages, completions);
        assertSame(previous, SecurityContextHolder.getContext());
    }
}
