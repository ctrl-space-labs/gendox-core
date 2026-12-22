package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ChatThreadDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ChatThreadLastMessageDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.ChatThreadCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.ChatThreadDocumentsRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.ChatThreadMemberRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.ChatThreadRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.ChatThreadPredicates;
import jakarta.transaction.Transactional;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.Optional;
import java.math.BigDecimal;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.ConversationPreference;
import java.util.UUID;

@Service
public class ChatThreadService {

    private final ProjectService projectService;
    private final DocumentService documentService;
    private final ChatThreadDocumentsRepository chatThreadDocumentsRepository;
    private ChatThreadRepository chatThreadRepository;
    private ChatThreadMemberRepository chatThreadMemberRepository;


    @Autowired
    public ChatThreadService(ChatThreadRepository chatThreadRepository,
                             ChatThreadMemberRepository chatThreadMemberRepository,
                             @Lazy ProjectService projectService,
                             @Lazy DocumentService documentService,
                             ChatThreadDocumentsRepository chatThreadDocumentsRepository) {
        this.chatThreadRepository = chatThreadRepository;
        this.chatThreadMemberRepository = chatThreadMemberRepository;
        this.projectService = projectService;
        this.documentService = documentService;
        this.chatThreadDocumentsRepository = chatThreadDocumentsRepository;
    }

    // getOptionalChatThreadById
    // getChatThreadById
    // getChatThreads (by criteria)
    // createChatThread

    public Optional<ChatThread> getOptionalById(UUID id) {
        return chatThreadRepository.findById(id);
    }

    public ChatThread getById(UUID id) throws GendoxException {
        return this.getOptionalById(id)
                .orElseThrow(() -> new GendoxException("CHAT_THREAD_NOT_FOUND", "Chat Thread not found with id: " + id, HttpStatus.NOT_FOUND));
    }

    public Page<ChatThreadLastMessageDTO> getAllChatThreads(ChatThreadCriteria criteria, Pageable pageable, UUID viewerId) throws GendoxException {
        if (pageable == null) {
            throw new GendoxException("Pageable cannot be null", "pageable.null", HttpStatus.BAD_REQUEST);
        }
        return chatThreadRepository.findAllThreads(ChatThreadPredicates.build(criteria), pageable, viewerId);
    }

    @Transactional
    public ConversationPreference organize(UUID threadId, UUID userId, ConversationPreference preference) throws GendoxException {
        var member = chatThreadMemberRepository.findByChatThread_IdAndUserId(threadId, userId)
                .orElseThrow(() -> new GendoxException("CHAT_THREAD_NOT_FOUND", "Conversation not found", HttpStatus.NOT_FOUND));
        member.organize(preference.status(), preference.sortRank() == null ? null : new BigDecimal(preference.sortRank()));
        return ConversationPreference.of(member.getConversationStatus(), member.getSortRank());

    }

    public ChatThread createChatThread(ChatThread chatThread) {

        chatThread = chatThreadRepository.save(chatThread);
        chatThreadMemberRepository.saveAll(chatThread.getChatThreadMembers());
        return chatThread;
    }

    public ChatThread updateChatThread(UUID threadId, ChatThreadDTO chatThreadDTO) throws GendoxException {
        ChatThread existingChatThread = this.getById(threadId);
        existingChatThread.setName(chatThreadDTO.getName());

        return chatThreadRepository.save(existingChatThread);
    }

    public void deActiveChatThread(UUID threadId) throws GendoxException {
        ChatThread existingChatThread = this.getById(threadId);
        existingChatThread.setActive(false);
        chatThreadRepository.save(existingChatThread);
    }

    public void deleteChatThread(UUID threadId) throws GendoxException {
        this.deleteChatThreadMembersByThreadId(threadId);
        chatThreadRepository.deleteById(threadId);
    }

    public void deleteChatThreadMembersByThreadId(UUID threadId) {
        chatThreadMemberRepository.deleteByChatThread_Id(threadId);
    }


    @Transactional
    public ChatThreadDocument createThreadDocument(UUID projectId,
                                                   UUID documentId,
                                                   UUID threadId) throws GendoxException {

        Project project = projectService.getProjectById(projectId);

        DocumentInstance documentInstance = documentService.getDocumentInstanceById(documentId);

        // Optional: prevent duplicates (recommended)
        Optional<ChatThreadDocument> existing = chatThreadDocumentsRepository
                .findByProjectIdAndDocumentIdAndThreadId(projectId, documentId, threadId);

        if (existing.isPresent()) {
            return existing.get();
        }

        ChatThreadDocument ctd = new ChatThreadDocument();
        ctd.setProject(project);
        ctd.setDocumentId(documentInstance.getId());
        ctd.setThreadId(threadId);

        return chatThreadDocumentsRepository.save(ctd);
    }


}
