package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.MessageLocalContext;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.AccessCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AutomationRepository.Work;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Semaphore;

@Component
@RequiredArgsConstructor
@Slf4j
public class AutomationWorker {
    static final String CONTEXT = "GENDOX_AUTOMATION";
    private final AutomationService automations;
    private final AutomationRepository runs;
    private final OrganizationRepository organizations;
    private final UserService users;
    private final ProjectService projects;
    private final SecurityUtils security;
    private final SubscriptionValidationService subscriptions;
    private final MessageService messages;
    private final CompletionService completions;
    private final TaskExecutor taskExecutor;
    private final Semaphore slots = new Semaphore(4);

    @Scheduled(fixedDelayString = "${gendox.automations.poll:5s}")
    public void tick() {
        automations.enqueueDue();
        while (slots.tryAcquire()) {
            try {
                var job = runs.claim();
                if (job.isEmpty()) {
                    slots.release();
                    return;
                }
                taskExecutor.execute(() -> {
                    try {
                        execute(job.get());
                    } finally {
                        slots.release();
                    }
                });
            } catch (RuntimeException e) {
                slots.release();
                throw e;
            }
        }
    }

    void execute(Work work) {
        var a = work.automation();
        var previous = SecurityContextHolder.getContext();
        try {
            var owner = users.getUserProfileByUserId(a.ownerId());
            var scope = AccessCriteria.builder().projectIds(Set.of(a.projectId().toString())).build();
            var project = projects.getProjectById(a.projectId());
            if (!a.ownerId().toString().equals(owner.getId()) || !a.organizationId().equals(project.getOrganizationId())
                    || !Boolean.TRUE.equals(project.getActive())
                    || !organizations.findById(a.organizationId()).map(o -> !Boolean.FALSE.equals(o.getActive())).orElse(false)
                    || !security.hasAuthority(owner, "OP_UPDATE_PROJECT", scope)
                    || !security.hasAuthority(owner, "OP_READ_DOCUMENT", scope)) {
                runs.finish(work.runId(), "ACCESS_DENIED");
                return;
            }
            var auth = UsernamePasswordAuthenticationToken.authenticated(owner, null, List.of());
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(auth);
            SecurityContextHolder.setContext(context);

            subscriptions.validateChatMessage(project, auth, null);
            Message prompt = new Message();
            prompt.setProjectId(a.projectId());
            prompt.setValue(a.prompt());
            var marker = new MessageLocalContext();
            marker.setMessage(prompt);
            marker.setContextTypeName(CONTEXT);
            marker.setValue("Run time " + ZonedDateTime.now(ZoneId.of(a.zone())).withNano(0));
            prompt.getLocalContexts().add(marker);
            var saved = messages.createMessage(prompt);
            runs.started(work.runId(), saved.getThreadId(), saved.getId());
            var listener = CompletionListener.none().answeringApprovals(true);
            completions.getCompletionSearch(saved, project, listener);
            runs.finish(work.runId(), listener.getWaitingTurn() == null ? "COMPLETED" : "WAITING_FOR_TOOLS");
        } catch (Exception e) {
            log.warn("Automation run {} failed ({})", work.runId(), e.getClass().getSimpleName());
            boolean limited = e instanceof GendoxException error
                    && Set.of("MAX_MESSAGES_EXCEED", "RATE_LIMIT_EXCEEDED").contains(error.getErrorCode());
            runs.finish(work.runId(), limited ? "LIMIT_REACHED" : "FAILED");
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
