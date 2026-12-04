package dev.ctrlspace.gendox.gendoxcoreapi.services;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.stereotype.Service;

import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.MessageDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.AiModelMessage;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ChatThread;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ChatThreadMember;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.MessageSection;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.DocumentInstanceSectionDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.MessageMetadataDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.MessageCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.MessageRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.MessageSectionRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.MessagePredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import jakarta.annotation.Nullable;
import jakarta.transaction.Transactional;

@Service
public class MessageService {

    private static final int MAX_FEEDBACK_COMMENT_LENGTH = 2000;

    private MessageRepository messageRepository;

    private MessageSectionRepository messageSectionRepository;
    private SecurityUtils securityUtils;
    private ChatThreadService chatThreadService;
    private ProjectAgentService projectAgentService;

    @Autowired
    public MessageService(MessageRepository messageRepository,
                          MessageSectionRepository messageSectionRepository,
                          SecurityUtils securityUtils,
                          ChatThreadService chatThreadService,
                          ProjectAgentService projectAgentService) {
        this.messageRepository = messageRepository;
        this.messageSectionRepository = messageSectionRepository;
        this.securityUtils = securityUtils;
        this.chatThreadService = chatThreadService;
        this.projectAgentService = projectAgentService;
    }


    public Page<Message> getAllMessagesByCriteria(MessageCriteria criteria, Pageable pageable) {
        return messageRepository.findAll(MessagePredicates.build(criteria), pageable);
    }

    /** Whether a user question was sent in the thread after {@code question}. */
    public boolean hasNewerQuestion(Message question) {
        return messageRepository.existsByThreadIdAndRoleAndCreatedAtAfter(question.getThreadId(), "user", question.getCreatedAt());
    }

    public Message getMessageById(UUID messageId) throws GendoxException {
        return messageRepository.findById(messageId)
                .orElseThrow(() -> new GendoxException("MESSAGE_NOT_FOUND",
                        "Message not found: " + messageId,
                        org.springframework.http.HttpStatus.NOT_FOUND));
    }

    /**
     * Saves the 👍 / 👎 and comment on an answer. Only the feedback fields of {@code update} are read;
     * a null feedback clears it.
     */
    public Message updateFeedback(UUID messageId, MessageDTO update) throws GendoxException {
        Message message = getMessageById(messageId);
        if (!"assistant".equals(message.getRole())) {
            throw new GendoxException("FEEDBACK_ONLY_ON_ANSWERS", "Feedback can only be given on an answer of the agent",
                    org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        Integer feedback = update.getFeedback();
        if (feedback != null && feedback != 1 && feedback != -1) {
            throw new GendoxException("INVALID_FEEDBACK", "Feedback must be 1, -1 or null",
                    org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        String comment = update.getFeedbackComment();
        if (comment != null && comment.length() > MAX_FEEDBACK_COMMENT_LENGTH) {
            throw new GendoxException("FEEDBACK_COMMENT_TOO_LONG", "The comment can be at most " + MAX_FEEDBACK_COMMENT_LENGTH + " characters",
                    org.springframework.http.HttpStatus.BAD_REQUEST);
        }
        message.setFeedback(feedback);
        message.setFeedbackComment(feedback == null || comment == null || comment.isBlank() ? null : comment.strip());
        return messageRepository.save(message);
    }

    /** The message with its local contexts (and the contexts' documents) loaded. */
    public Message getMessageWithLocalContexts(UUID messageId) throws GendoxException {
        return messageRepository.findWithLocalContextsById(messageId)
                .orElseThrow(() -> new GendoxException("MESSAGE_NOT_FOUND",
                        "Message not found: " + messageId,
                        org.springframework.http.HttpStatus.NOT_FOUND));
    }

    /** The messages saved in the thread after the given one, oldest first. */
    public List<Message> getMessagesAfter(Message message) {
        return messageRepository.findByThreadIdAndCreatedAtAfterOrderByCreatedAtAsc(message.getThreadId(), message.getCreatedAt());
    }

    /** Links the sections to the message, e.g. the sections an answer was based on. */
    public Message linkSections(Message message, List<MessageSection> sections) {
        for (MessageSection section : sections) {
            section.setMessage(message);
        }
        return updateMessageWithSections(message, messageSectionRepository.saveAll(sections));
    }

    public List<MessageSection> getMessageSectionsBySectionId(UUID sectionId) {
        return messageSectionRepository.findAllBySectionId(sectionId);
    }

    public Message createMessage(Message message) {

        message.setId(UUID.randomUUID());
        ProjectAgent agent = null;
        if (message.getThreadId() == null) {
            agent = projectAgentService.getAgentByProjectId(message.getProjectId());
            ChatThread chatThread = createThreadForMessage(Arrays.asList(securityUtils.getUserId(), agent.getUserId()), message.getProjectId());
            message.setThreadId(chatThread.getId());
        }


        // @CreatedBy and @LastModifiedBy are not set in the Message entity
        // because some messages will have custom values, so we need to control this manually
        if (message.getCreatedBy() == null) {
            message.setCreatedBy(securityUtils.getUserId());
            message.setUpdatedBy(securityUtils.getUserId());
        }

        if (message.getRole() == null) {
            message.setRole("user");
        }

        message = messageRepository.save(message);

        return message;
    }

    public ChatThread createThreadForMessage(List<UUID> memberIds, UUID projectId) {
        return this.createThreadForMessage(memberIds, projectId, null);
    }

    public ChatThread createThreadForMessage(List<UUID> memberIds, UUID projectId, @Nullable String threadName) {
        ChatThread chatThread = new ChatThread();

        chatThread.setName("Chat Thread");
        if (threadName != null) {
            chatThread.setName(threadName);
        }

        chatThread.setProjectId(projectId);

        for (UUID memberId : memberIds) {
            ChatThreadMember member = new ChatThreadMember();
            member.setUserId(memberId);
            member.setChatThread(chatThread);
            chatThread.getChatThreadMembers().add(member);
        }

        // Public thread rule: exactly 2 entries and exactly 1 is null
        long nullCount = memberIds.stream().filter(Objects::isNull).count();
        if (memberIds.size() == 2 && nullCount == 1) {
            chatThread.setPublicThread(true);
        }

        return chatThreadService.createChatThread(chatThread);
    }

    public Message updateMessageWithSections(Message message, List<MessageSection> messageSections) {
        message.setMessageSections(messageSections);
        message = messageRepository.save(message);

        return message;

    }


    public List<MessageSection> createMessageSections(List<DocumentInstanceSectionDTO> sections, Message message, Boolean completionParticipant) throws GendoxException {
        List<MessageSection> messageSections = new ArrayList<>();

        for (DocumentInstanceSectionDTO documentInstanceSection : sections) {
            MessageSection messageSection = new MessageSection();
            messageSection.setSectionId(documentInstanceSection.getId());
            messageSection.setMessage(message);
            messageSection.setCompletionParticipant(completionParticipant);
            messageSection.setDocumentId(documentInstanceSection.getDocumentInstanceDTO().getId());
            messageSections.add(messageSection);
        }

        messageSections = messageSectionRepository.saveAll(messageSections);


        return messageSections;
    }


    public MessageSection createMessageSection(MessageSection messageSection) throws GendoxException {
        messageSection = messageSectionRepository.save(messageSection);
        return messageSection;
    }

    public void deleteMessageSection(UUID sectionId) {
        List<MessageSection> messageSections = messageSectionRepository.findAllBySectionId(sectionId);
        messageSectionRepository.deleteAll(messageSections);
//        messageSectionRepository.deleteAllBySectionId(sectionId);
    }

    public  List<MessageMetadataDTO> getAllMessagesMetadataByMessageId(UUID messageId){

        return messageRepository.getMessageMetadataByMessageId(messageId);

    }


    /**
     * The earlier turns of the message's thread, oldest first. A turn is a user message with everything
     * after it: tool calls, tool results and the answer. Whole turns only, so the history starts at a
     * question however many tool calls a turn made.
     *
     * The latest turns come in chunks of #windowTurns:
     * e.g. chunks of 10 turns -> |.....10......|......10......|.....3.....|
     * brings the latest 13 turns (10 + 3); the start moves a whole chunk at a time, which is useful for
     * the LLM API caching.
     *
     * @param message     the question; only turns before it are returned
     * @param windowTurns the size of a chunk, in turns
     */
    public List<AiModelMessage> getPreviousMessages(Message message, int windowTurns) {
        List<AiModelMessage> previousMessages = new ArrayList<>(
                messageRepository.findPreviousMessages(message.getThreadId(), message.getCreatedAt(), windowTurns));
        // the query returns the newest first
        Collections.reverse(previousMessages);
        return previousMessages;
    }

    @Transactional
    public void deleteMessageSectionsByDocumentId(UUID documentId) {
        if (documentId != null) {
            messageSectionRepository.deleteByDocumentId(documentId);
        }
    }


    public boolean areAllMessagesInThread(UUID threadId, List<UUID> messageIds) {
        if (threadId == null || messageIds == null || messageIds.isEmpty()) return false;

        // normalize (dedupe + remove nulls)
        Set<UUID> requested = messageIds.stream()
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());

        if (requested.isEmpty()) return false;

        // 1 query: returns only ids that belong to thread
        List<UUID> validList = messageRepository.findIdsByThreadIdAndIdIn(threadId, new ArrayList<>(requested));
        Set<UUID> valid = new HashSet<>(validList);

        // if all requested ids are in valid, then the client request is valid
        return valid.containsAll(requested);
    }

}
