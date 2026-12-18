package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.CompletionTurn;
import dev.ctrlspace.gendox.gendoxcoreapi.model.CompletionTurn.PendingCall;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.CompletionStatusDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.CompletionTurnRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.MessageRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Lazy;
import org.springframework.http.HttpStatus;
import org.springframework.lang.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Chat turns that wait for CLIENT tool results (#518): the page or app runs the tool and posts the
 * result back, and the turn continues once every waiting call has one. The backend sets no time limit:
 * a call waits until its result arrives or a new user message cancels it. A turn that fails is saved
 * as FAILED, so its status says so at once.
 */
@Service
public class CompletionTurnService {

    private static final Logger logger = LoggerFactory.getLogger(CompletionTurnService.class);

    // A turn whose latest message is newer than this, and is not a final answer, is shown as generating
    private static final Duration GENERATING_WINDOW = Duration.ofMinutes(5);

    private static final String CANCELLED_RESULT = "{\"error\":\"CLIENT_TOOL_CANCELLED\",\"message\":\"The user sent a new message before the page returned a result\"}";

    private final CompletionTurnRepository turnRepository;
    private final MessageRepository messageRepository;
    private final MessageService messageService;
    private final ProjectService projectService;
    private final CompletionService completionService;
    private final SecurityUtils securityUtils;
    private final AutomationAccessService automationAccess;

    public CompletionTurnService(CompletionTurnRepository turnRepository,
                                 MessageRepository messageRepository,
                                 MessageService messageService,
                                 ProjectService projectService,
                                 @Lazy CompletionService completionService,
                                 SecurityUtils securityUtils,
                                 AutomationAccessService automationAccess) {
        this.automationAccess = automationAccess;
        this.turnRepository = turnRepository;
        this.messageRepository = messageRepository;
        this.messageService = messageService;
        this.projectService = projectService;
        this.completionService = completionService;
        this.securityUtils = securityUtils;
    }

    /**
     * Stops the turn of {@code userMessage} to wait for the given calls of {@code assistant}. A turn that
     * waits again after resuming keeps its row, so the session that may answer stays the same.
     */
    @Transactional
    public CompletionTurn suspend(Message userMessage, Message assistant, List<PendingCall> calls, int iteration) {
        return suspend(userMessage, assistant, calls, iteration, null);
    }

    /**
     * As {@link #suspend(Message, Message, List, int)}, for a turn whose anonymous session was given
     * {@code startToken} when it started ({@link #startToken(Message)}); a new turn keeps that token's hash.
     */
    @Transactional
    public CompletionTurn suspend(Message userMessage, Message assistant, List<PendingCall> calls, int iteration,
                                  @Nullable String startToken) {
        CompletionTurn turn = turnRepository.findById(userMessage.getId()).orElseGet(() -> newTurn(userMessage, startToken));
        turn.setAssistantMessageId(assistant.getId());
        turn.setStatus(CompletionTurn.WAITING_FOR_TOOLS);
        turn.setPendingCalls(new ArrayList<>(calls));
        turn.setIteration(iteration);
        String resumeToken = turn.getResumeToken();
        turn = turnRepository.save(turn);
        turn.setResumeToken(resumeToken);
        return turn;
    }

    // The turn row reuses the id of its user message: one turn per user message
    private CompletionTurn newTurn(Message userMessage, @Nullable String startToken) {
        CompletionTurn turn = new CompletionTurn();
        turn.setId(userMessage.getId());
        turn.setThreadId(userMessage.getThreadId());
        turn.setProjectId(userMessage.getProjectId());
        turn.setUserMessageId(userMessage.getId());
        turn.setCreatedAt(Instant.now());
        turn.setActorId(securityUtils.getUserId());
        if (turn.getActorId() == null) {
            String resumeToken = startToken != null ? startToken : newResumeToken();
            turn.setResumeToken(resumeToken);
            turn.setSessionHash(sha256(resumeToken));
        }
        return turn;
    }

    /**
     * The resume token an anonymous session gets when its turn starts, so a page reloaded before the turn
     * waits for tools can still answer them. Null for a signed-in user (checked by user), and for a turn that
     * already exists: its session got its token before.
     */
    public @Nullable String startToken(Message userMessage) {
        if (securityUtils.getUserId() != null || turnRepository.existsById(userMessage.getId())) {
            return null;
        }
        return newResumeToken();
    }

    private static String newResumeToken() {
        return UUID.randomUUID() + "." + UUID.randomUUID();
    }

    /**
     * Saves the result of one CLIENT call of the thread's waiting turn. Returns the turn, now RESUMED,
     * once every call it waits for has a result; empty while it still waits for others, or when the
     * same result was already saved (a retry).
     */
    @Transactional
    public Optional<CompletionTurn> saveResult(UUID threadId, String toolCallId, String value,
                                               UUID projectId, String resumeToken) throws GendoxException {
        if (threadId == null || toolCallId == null || value == null) {
            throw new GendoxException("INVALID_TOOL_RESULT", "A tool result needs a threadId, a toolCallId and a value", HttpStatus.BAD_REQUEST);
        }
        Optional<CompletionTurn> waiting = turnRepository.lockWaitingTurn(threadId);
        Optional<PendingCall> call = waiting.flatMap(turn -> pendingCall(turn, toolCallId))
                .filter(pending -> !pending.isApproved());
        if (call.isEmpty()) {
            if (!isApproval(value)) {
                // A repeated approval is ignored
                requireSaved(threadId, toolCallId, value);
            }
            return Optional.empty();
        }

        CompletionTurn turn = waiting.get();
        if (!turn.getProjectId().equals(projectId) || !canAnswer(turn, resumeToken)) {
            throw forbidden();
        }
        if (call.get().runsOnServer()) automationAccess.requireAccessToScheduledTurn(turn);
        List<PendingCall> calls = new ArrayList<>(turn.getPendingCalls());
        if (call.get().runsOnServer() && isApproval(value)) {
            // An allowed server call runs when the turn resumes
            calls.set(calls.indexOf(call.get()), call.get().withApproved());
        } else {
            saveToolMessage(turn, call.get(), value);
            calls.remove(call.get());
        }
        turn.setPendingCalls(calls);
        if (calls.stream().anyMatch(pending -> !pending.isApproved())) {
            turnRepository.save(turn);
            return Optional.empty();
        }
        turn.setStatus(CompletionTurn.RESUMED);
        return Optional.of(turnRepository.save(turn));
    }

    /** The server calls the user allowed. */
    public static List<PendingCall> approvedCalls(CompletionTurn turn) {
        return turn.getPendingCalls().stream().filter(PendingCall::isApproved).toList();
    }

    /**
     * Whether the answer allows a SERVER call: {@code {"approved": true}}. Any other answer is saved as the result.
     */
    static boolean isApproval(String value) {
        return value != null && value.replaceAll("\\s", "").equals("{\"approved\":true}");
    }

    private static Optional<PendingCall> pendingCall(CompletionTurn turn, String toolCallId) {
        return turn.getPendingCalls().stream()
                .filter(pending -> pending.id().equals(toolCallId))
                .findFirst();
    }

    /** A call that is no longer waiting is fine only when the very same result was saved for it. */
    private void requireSaved(UUID threadId, String toolCallId, String value) throws GendoxException {
        Optional<Message> saved = messageRepository
                .findFirstByThreadIdAndRoleAndToolCallIdOrderByCreatedAtDesc(threadId, "tool", toolCallId);
        if (saved.isEmpty()) {
            throw new GendoxException("TOOL_CALL_NOT_WAITING", "This tool call is not waiting for a result", HttpStatus.CONFLICT);
        }
        if (!saved.get().getValue().equals(value)) {
            throw new GendoxException("TOOL_RESULT_CONFLICT", "A different result is already saved for this tool call", HttpStatus.CONFLICT);
        }
    }

    /** A new user message ends a waiting turn: its unanswered calls are answered as cancelled. */
    @Transactional
    public List<Message> cancelWaitingTurn(UUID threadId) throws GendoxException {
        Optional<CompletionTurn> waiting = turnRepository.lockWaitingTurn(threadId);
        if (waiting.isEmpty()) {
            return List.of();
        }
        CompletionTurn turn = waiting.get();
        List<Message> cancelled = new ArrayList<>();
        for (PendingCall call : turn.getPendingCalls()) {
            cancelled.add(saveToolMessage(turn, call, CANCELLED_RESULT));
        }
        turn.setPendingCalls(new ArrayList<>());
        turn.setStatus(CompletionTurn.CANCELLED);
        turnRepository.save(turn);
        return cancelled;
    }

    /**
     * Saves the turn of {@code question} as FAILED, so its status says so at once. A new question starts
     * a turn of its own, which ends the failed state. Never throws, so the original error is the one reported;
     * not @Transactional, so a failed save throws here, inside the try, rather than at commit.
     */
    public void fail(Message question) {
        try {
            CompletionTurn turn = turnRepository.findById(question.getId()).orElseGet(() -> newTurn(question, null));
            turn.setStatus(CompletionTurn.FAILED);
            turn.setPendingCalls(new ArrayList<>());
            turnRepository.save(turn);
        } catch (Exception e) {
            logger.warn("Could not save the failed turn of message {}", question.getId(), e);
        }
    }

    public CompletionStatusDTO getStatus(UUID threadId, String resumeToken) {
        Optional<CompletionTurn> waiting = turnRepository.findByThreadIdAndStatus(threadId, CompletionTurn.WAITING_FOR_TOOLS);
        if (waiting.isPresent()) {
            CompletionTurn turn = waiting.get();
            return CompletionStatusDTO.waiting(turn, canAnswer(turn, resumeToken));
        }
        Optional<Message> latest = messageRepository.findFirstByThreadIdOrderByCreatedAtDesc(threadId);
        if (latest.isEmpty() || isFinalAnswer(latest.get())) {
            return CompletionStatusDTO.of(threadId, "IDLE");
        }
        Optional<CompletionTurn> failed = failedLatestTurn(threadId);
        if (failed.isPresent()) {
            return CompletionStatusDTO.failed(failed.get());
        }
        // No state is kept while a turn generates: a recent message that is not a final answer means it still runs
        if (latest.get().getCreatedAt().isAfter(Instant.now().minus(GENERATING_WINDOW))) {
            return CompletionStatusDTO.of(threadId, "GENERATING");
        }
        return CompletionStatusDTO.of(threadId, "IDLE");
    }

    // The turn of the thread's latest question, when it failed. A turn's id is its question's id.
    private Optional<CompletionTurn> failedLatestTurn(UUID threadId) {
        return messageRepository.findFirstByThreadIdAndRoleOrderByCreatedAtDesc(threadId, "user")
                .flatMap(question -> turnRepository.findById(question.getId()))
                .filter(turn -> CompletionTurn.FAILED.equals(turn.getStatus()));
    }

    private static boolean isFinalAnswer(Message message) {
        boolean hasToolCalls = message.getToolCalls() != null && !message.getToolCalls().isEmpty();
        return "assistant".equals(message.getRole()) && !hasToolCalls
                && message.getValue() != null && !message.getValue().isBlank();
    }

    private Message saveToolMessage(CompletionTurn turn, PendingCall call, String value) throws GendoxException {
        UUID agentUserId = projectService.getProjectById(turn.getProjectId()).getProjectAgent().getUserId();
        Message result = new Message();
        result.setRole("tool");
        result.setName(call.name());
        result.setToolCallId(call.id());
        result.setValue(value);
        result.setThreadId(turn.getThreadId());
        result.setProjectId(turn.getProjectId());
        result.setCreatedBy(agentUserId);
        result.setUpdatedBy(agentUserId);
        return messageService.createMessage(result);
    }

    private boolean canAnswer(CompletionTurn turn, String resumeToken) {
        if (turn.getActorId() != null) {
            return turn.getActorId().equals(securityUtils.getUserId());
        }
        if (resumeToken == null) {
            return false;
        }
        return MessageDigest.isEqual(turn.getSessionHash().getBytes(StandardCharsets.UTF_8),
                sha256(resumeToken).getBytes(StandardCharsets.UTF_8));
    }

    private static GendoxException forbidden() {
        return new GendoxException("FORBIDDEN_COMPLETION_TURN", "This session cannot answer these tool calls", HttpStatus.FORBIDDEN);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
