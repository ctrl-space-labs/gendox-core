package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.messages.postgres.QueueProducerService;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.criteria.DocumentCriteria;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.*;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.specifications.DocumentPredicates;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.templates.agents.FileListing;
import jakarta.persistence.EntityManager;
import jakarta.transaction.Transactional;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.*;
import java.util.stream.Collectors;


@Service
public class DocumentService {

    private static final Logger logger = LoggerFactory.getLogger(DocumentService.class);
    private final SecurityUtils securityUtils;
    private final UploadService uploadService;
    private final QueueProducerService queueProducerService;

    private DocumentInstanceRepository documentInstanceRepository;
    private DocumentSectionService documentSectionService;
    private ProjectDocumentService projectDocumentService;
    private TypeService typeService;
    private AuditLogsService auditLogsService;
    private SubscriptionValidationService subscriptionValidationService;
    private TaskNodeService taskNodeService;
    private EntityManager entityManager;
    private DownloadService downloadService;

    private final String documentUploadTopicName;


    @Autowired
    public DocumentService(DocumentInstanceRepository documentInstanceRepository,
                           DocumentSectionService documentSectionService,
                           ProjectDocumentService projectDocumentService,
                           TypeService typeService,
                           AuditLogsService auditLogsService,
                           SubscriptionValidationService subscriptionValidationService,
                           EntityManager entityManager,
                           TaskNodeService taskNodeService,
                           @Value("${gendox.topics.document-upload}") String documentUploadTopicName,
                           DownloadService downloadService, SecurityUtils securityUtils, UploadService uploadService, QueueProducerService queueProducerService) {
        this.documentInstanceRepository = documentInstanceRepository;
        this.documentSectionService = documentSectionService;
        this.projectDocumentService = projectDocumentService;
        this.typeService = typeService;
        this.auditLogsService = auditLogsService;
        this.subscriptionValidationService = subscriptionValidationService;
        this.entityManager = entityManager;
        this.taskNodeService = taskNodeService;
        this.documentUploadTopicName = documentUploadTopicName;
        this.downloadService = downloadService;
        this.securityUtils = securityUtils;
        this.uploadService = uploadService;
        this.queueProducerService = queueProducerService;
    }


    public DocumentInstance getDocumentInstanceById(UUID id) throws GendoxException {
        return documentInstanceRepository.findDocumentInstanceById(id)
                .orElseThrow(() -> new GendoxException("DOCUMENT_NOT_FOUND", "Document not found with id: " + id, HttpStatus.NOT_FOUND));

    }

    /** A document as an agent sees it ({@link FileListing}): under ./uploads when it was uploaded to a chat, else ./knowledge. */
    public String getFileLine(UUID id) throws GendoxException {
        String directory = documentInstanceRepository.isChatUpload(id) ? FileListing.UPLOADS : FileListing.KNOWLEDGE;
        return FileListing.line(directory, getDocumentInstanceById(id));
    }


    public Page<DocumentInstance> getAllDocuments(DocumentCriteria criteria) throws GendoxException {
        return this.getAllDocuments(criteria, PageRequest.of(0, 100));
    }


    public Page<DocumentInstance> getAllDocuments(DocumentCriteria criteria, Pageable pageable) throws GendoxException {
        Page<DocumentInstance> page = documentInstanceRepository.findAll(DocumentPredicates.build(criteria), pageable);
        logger.info("Fetched {} docs, criteria={}", page.getNumberOfElements(), criteria);

        return page;

    }

    public DocumentInstance getDocumentByFileName(UUID projectId, UUID organizationId, String fileName) throws GendoxException {
        return documentInstanceRepository.findByProjectIdAndOrganizationIdAndFileName(projectId, organizationId, fileName)
                .orElse(null);
    }

    /** The project's own instance of the content at {@code remoteUrl}, or null when the project has none. */
    public DocumentInstance getProjectDocumentByRemoteUrl(UUID projectId, String remoteUrl) {
        return documentInstanceRepository.findByProjectIdAndRemoteUrl(projectId, remoteUrl).orElse(null);
    }

    public DocumentInstance getDocumentByRemoteUrl(UUID organizationId, String remoteUrl) throws GendoxException {
        return documentInstanceRepository.findByOrganizationIdAndRemoteUrl(organizationId, remoteUrl)
                .orElse(null);
    }

    public DocumentInstance getDocumentByProjectIdAndOrganizationIdAndTitle(UUID projectId, DocumentInstance instance) throws GendoxException {
        return documentInstanceRepository.findByProjectIdAndOrganizationIdAndTitle(projectId, instance.getOrganizationId(), instance.getTitle())
                .orElse(null);
    }

    public DocumentInstance createDocumentInstance(DocumentInstance documentInstance) throws GendoxException, IOException {


        if (documentInstance.getId() == null) {
            documentInstance.setId(UUID.randomUUID());
        }

        // if file size bytes is null do it 0
        if (documentInstance.getFileSizeBytes() == null) {
            documentInstance.setFileSizeBytes(0L);
        }

        documentInstance.setNumberOfPages(countDocumentPages(documentInstance));

//         Check if the organization has reached the maximum number of documents allowed
        if (!subscriptionValidationService.canCreateDocuments(documentInstance.getOrganizationId())) {
            throw new GendoxException("MAX_DOCUMENTS_REACHED", "Maximum number of documents reached for this organization", HttpStatus.BAD_REQUEST);
        }

        // Check if the organization has reached the maximum document size allowed
        if (!subscriptionValidationService.canCreateDocumentsSize(documentInstance.getOrganizationId(), documentInstance.getFileSizeBytes().intValue())) {
            throw new GendoxException("MAX_DOCUMENT_SIZE_REACHED", "Maximum document size reached for this organization", HttpStatus.BAD_REQUEST);
        }

        // Check if the organization has reached the maximum number of document pages allowed
        if (!subscriptionValidationService.canCreateDocumentPages(documentInstance.getOrganizationId(), documentInstance.getNumberOfPages())) {
            throw new GendoxException("MAX_DOCUMENT_PAGES_REACHED", "Maximum number of document pages reached for this organization", HttpStatus.BAD_REQUEST);
        }

        // Save the DocumentInstance first to save its ID
        documentInstance = documentInstanceRepository.save(documentInstance);

        return documentInstance;
    }

    @Transactional
    public DocumentInstance updateDocument(DocumentInstance updatedDocument) throws GendoxException {
        UUID documentId = updatedDocument.getId();
        DocumentInstance existingDocument = this.getDocumentInstanceById(documentId);

        if (updatedDocument.getDocumentTemplateId() != null) {
            existingDocument.setDocumentTemplateId(updatedDocument.getDocumentTemplateId());
        }
        if (updatedDocument.getRemoteUrl() != null) {
            existingDocument.setRemoteUrl(updatedDocument.getRemoteUrl());
        }
        if (updatedDocument.getDocumentIsccCode() != null) {
            existingDocument.setDocumentIsccCode(updatedDocument.getDocumentIsccCode());
        }
        if (updatedDocument.getTitle() != null) {
            existingDocument.setTitle(updatedDocument.getTitle());
        }
        if (updatedDocument.getFileType() != null) {
            existingDocument.setFileType(updatedDocument.getFileType());
        }
        if (updatedDocument.getContentId() != null) {
            existingDocument.setContentId(updatedDocument.getContentId());
        }
        if (updatedDocument.getUpdatedBy() != null) {
            existingDocument.setUpdatedBy(updatedDocument.getUpdatedBy());
        }
        if (updatedDocument.getOrganizationId() != null) {
            existingDocument.setOrganizationId(updatedDocument.getOrganizationId());
        }
        if (updatedDocument.getExternalUrl() != null) {
            existingDocument.setExternalUrl(updatedDocument.getExternalUrl());
        }
        if (updatedDocument.getDocumentSha256Hash() != null) {
            existingDocument.setDocumentSha256Hash(updatedDocument.getDocumentSha256Hash());
        }
        if (updatedDocument.getFileSizeBytes() != null) {
            Integer numberOfPages = countDocumentPages(existingDocument);
            long existingFileSizeBytes = existingDocument.getFileSizeBytes() != null ? existingDocument.getFileSizeBytes() : 0L;

            // only the difference from the replaced file counts against the limits
            if (!subscriptionValidationService.canCreateDocumentsSize(existingDocument.getOrganizationId(), (int) (updatedDocument.getFileSizeBytes() - existingFileSizeBytes))) {
                throw new GendoxException("MAX_DOCUMENT_SIZE_REACHED", "Maximum document size reached for this organization", HttpStatus.BAD_REQUEST);
            }
            if (!subscriptionValidationService.canCreateDocumentPages(existingDocument.getOrganizationId(), numberOfPages, existingDocument.getNumberOfPages())) {
                throw new GendoxException("MAX_DOCUMENT_PAGES_REACHED", "Maximum number of document pages reached for this organization", HttpStatus.BAD_REQUEST);
            }

            existingDocument.setFileSizeBytes(updatedDocument.getFileSizeBytes());
            existingDocument.setNumberOfPages(numberOfPages);
        }

        existingDocument.setUpdatedAt(Instant.now());

        existingDocument = documentInstanceRepository.save(existingDocument);

        return existingDocument;
    }


    // null when the pages can't be counted, e.g. for unsupported formats
    private Integer countDocumentPages(DocumentInstance documentInstance) {
        if (documentInstance.getRemoteUrl() == null) {
            return null;
        }
        try {
            String ext = downloadService.getFileExtension(documentInstance.getRemoteUrl());
            if (downloadService.isPagedFormat(ext) || downloadService.isTextExtractable(ext)) {
                return downloadService.countDocumentPages(documentInstance.getRemoteUrl());
            } else if (downloadService.isImageFile(ext)) {
                return 1;
            }
        } catch (Exception e) {
            logger.warn("Could not count pages for document {}: {}", documentInstance.getId(), e.getMessage());
        }
        return null;
    }

    /**
     * Gets the list of sections to be updated, added or deleted from the existing document
     * Adds new section to the list of existing sections
     * Updates existing sections
     * Deletes sections not available in the updated document
     *
     * @param updatedDocument
     * @param existingDocument
     */
    // TODO Giannis: This should be moved to the DocumentSectionService
    private void updateExistingSectionsList(DocumentInstance updatedDocument, DocumentInstance existingDocument) throws GendoxException {
        Set<String> existingSectionIds = existingDocument.getDocumentInstanceSections().stream()
                .map(DocumentInstanceSection::getId)
                .map(UUID::toString)
                .collect(Collectors.toSet());
        Set<String> updatedSectionIds = updatedDocument.getDocumentInstanceSections().stream()
                .map(DocumentInstanceSection::getId)
                .filter(Objects::nonNull)
                .map(UUID::toString)
                .collect(Collectors.toSet());

        for (DocumentInstanceSection updatedSection : updatedDocument.getDocumentInstanceSections()) {
            if (updatedSection.getId() != null && existingSectionIds.contains(updatedSection.getId().toString())) {
                documentSectionService.updateSection(updatedSection);
            } else {
                // Add new sections
                updatedSection.setDocumentInstance(existingDocument);
                documentSectionService.createNewSection(existingDocument, updatedSection.getSectionValue(), updatedSection.getDocumentSectionMetadata().getTitle());
            }
        }

        for (DocumentInstanceSection existingSection : existingDocument.getDocumentInstanceSections()) {
            if (!updatedSectionIds.contains(existingSection.getId().toString())) {
                //delete section
                documentSectionService.deleteSection(existingSection);
            }
        }

    }


    @Transactional
    public void deleteDocument(UUID documentIid, UUID projectId) throws GendoxException {
        DocumentInstance documentInstance = getDocumentInstanceById(documentIid);
        deleteDocument(documentInstance, projectId);
    }

    @Transactional
    public void deleteDocument(DocumentInstance documentInstance, UUID projectId) throws GendoxException {


        // Delete task nodes associated with this document
        taskNodeService.deleteDocumentNodeAndConnectionNodesByDocumentId(documentInstance.getId());
        documentSectionService.deleteSectionsByDocumentId(documentInstance.getId());

        // Delete any project-specific associations (make sure these are done in bulk too)
        projectDocumentService.deleteProjectDocument(documentInstance.getId(), projectId);

        // Continue with audit log deletion (unchanged)
        Type deleteDocumentType = typeService.getAuditLogTypeByName("DOCUMENT_DELETE");
        AuditLogs deleteDocumentAuditLogs = auditLogsService.createDefaultAuditLogs(deleteDocumentType);
        deleteDocumentAuditLogs.setProjectId(projectId);
        deleteDocumentAuditLogs.setOrganizationId(documentInstance.getOrganizationId());
        deleteDocumentAuditLogs.setAuditValue(documentInstance.getFileSizeBytes());

        auditLogsService.saveAuditLogs(deleteDocumentAuditLogs);
        documentInstanceRepository.deleteById(documentInstance.getId());


    }


    public DocumentInstance saveDocumentInstance(DocumentInstance documentInstance) {
        return documentInstanceRepository.save(documentInstance);
    }

    /** Stores the hash, token count and external URL found while splitting, without changing updatedAt. */
    public void updateSplitResult(DocumentInstance split) {
        documentInstanceRepository.updateSplitResult(split.getId(), split.getDocumentSha256Hash(), split.getTotalTokens(), split.getExternalUrl());
    }


    @Transactional
    public void deleteAllDocumentInstances(List<UUID> documentIds) throws GendoxException {
        if (documentIds == null || documentIds.isEmpty()) {
            throw new GendoxException("INVALID_INPUT", "Document IDs list cannot be null or empty", HttpStatus.BAD_REQUEST);
        }
        for (UUID documentId : documentIds) {
            UUID projectId = projectDocumentService.getProjectIdByDocumentId(documentId);
            try {
                this.deleteDocument(documentId, projectId);
                entityManager.flush();
                entityManager.clear();
                logger.info("Successfully deleted document Instance with ID: {}", documentId);
            } catch (Exception e) {
                logger.error("Failed to delete DocumentInstances with IDs: {}", documentIds, e);
                throw new GendoxException("DELETE_FAILED", "Failed to delete document instances", HttpStatus.INTERNAL_SERVER_ERROR);
            }
        }


    }


    @Transactional(rollbackOn = Exception.class)
    public @NotNull DocumentInstance uploadSingleFile(MultipartFile file, boolean messageAttachment, UUID threadId, UUID organizationId, UUID projectId) throws IOException, GendoxException, NoSuchAlgorithmException {
        return uploadSingleFile(file, messageAttachment, threadId, organizationId, projectId, null);
    }

    // with the address the content came from, e.g. a scraped web page
    @Transactional(rollbackOn = Exception.class)
    public @NotNull DocumentInstance uploadSingleFile(MultipartFile file, boolean messageAttachment, UUID threadId, UUID organizationId, UUID projectId,
                                                      String externalUrl) throws IOException, GendoxException, NoSuchAlgorithmException {
        UUID userId = securityUtils.getUserId();
        DocumentInstance documentInstance = uploadService.uploadFile(file, organizationId, projectId, messageAttachment, userId, threadId, externalUrl);

        DocumentCriteria.DocumentCriteriaBuilder documentCriteriaBuilder = DocumentCriteria
                .builder()
                .documentInstanceId(String.valueOf(documentInstance.getId()))
                .projectId(projectId.toString());

        if (messageAttachment)  {
            // split inline
            // files uploaded for messages need to synchronously be split ASAP, so the content is available for message completion
            // also chat thread documents are not part of the knowledge base, so they don't get selected by the split and training jobs
            documentSectionService.splitDocumentAndCreateSections(documentInstance, true);
        } else {
            // queue for splitting and training
            queueProducerService.convertAndSend(documentUploadTopicName, documentCriteriaBuilder.build(), Map.of());
        }
        return documentInstance;
    }


}
