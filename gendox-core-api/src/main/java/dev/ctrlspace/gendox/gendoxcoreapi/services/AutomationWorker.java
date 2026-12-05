package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.MessageLocalContext;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.AgentRunRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.AutomationService.Work;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.Semaphore;

@Component
@RequiredArgsConstructor
@Slf4j
public class AutomationWorker {
    static final String CONTEXT = "GENDOX_AUTOMATION";
    private final AutomationService automations;
    private final AgentRunRepository runs;
    private final AutomationAccessService access;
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
                var job = automations.claim();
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
            var authorized = access.requireAccess(a);
            var project = authorized.project();
            var auth = UsernamePasswordAuthenticationToken.authenticated(authorized.owner(), null, List.of());
            var context = SecurityContextHolder.createEmptyContext();
            context.setAuthentication(auth);
            SecurityContextHolder.setContext(context);

            subscriptions.validateChatMessage(project, project.getProjectAgent().getCompletionModel(), auth, null);
            Message prompt = new Message();
            prompt.setProjectId(a.getProjectId());
            prompt.setValue(a.getPrompt());
            var marker = new MessageLocalContext();
            marker.setMessage(prompt);
            marker.setContextTypeName(CONTEXT);
            marker.setValue("Run time " + Instant.now());
            prompt.getLocalContexts().add(marker);
            var saved = messages.createMessage(prompt);
            runs.started(work.runId(), saved.getThreadId(), saved.getId());
            var listener = CompletionListener.none().answeringApprovals(true);
            completions.getCompletionSearch(saved, project, null, listener);
            runs.finish(work.runId(), listener.getWaitingTurn() == null ? "COMPLETED" : "WAITING_FOR_TOOLS");
        } catch (Exception e) {
            log.warn("Automation run {} failed ({})", work.runId(), e.getClass().getSimpleName());
            String status = e instanceof GendoxException error ? switch (error.getErrorCode()) {
                case "AUTOMATION_ACCESS_DENIED", "USER_NOT_FOUND", "PROJECT_NOT_FOUND" -> "ACCESS_DENIED";
                case "MAX_MESSAGES_EXCEED", "RATE_LIMIT_EXCEEDED" -> "LIMIT_REACHED";
                default -> "FAILED";
            } : "FAILED";
            runs.finish(work.runId(), status);
        } finally {
            SecurityContextHolder.setContext(previous);
        }
    }
}
