package dev.ctrlspace.gendox.spring.batch.jobs.splitter.steps;

import com.amazonaws.AmazonClientException;
import com.amazonaws.services.s3.AmazonS3;
import com.amazonaws.services.s3.model.GetObjectMetadataRequest;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.ModelType;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ApiKey;
import dev.ctrlspace.gendox.gendoxcoreapi.model.DocumentInstance;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationWebSite;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.services.*;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CryptographyUtils;
import dev.ctrlspace.gendox.integrations.gendox.api.model.dto.ContentDTO;
import dev.ctrlspace.gendox.integrations.gendox.api.services.GendoxAPIIntegrationService;
import dev.ctrlspace.gendox.spring.batch.utils.JobExecutionParamConstants;
import jakarta.annotation.Nullable;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.batch.core.configuration.annotation.StepScope;
import org.springframework.batch.infrastructure.item.ItemProcessor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.nio.file.Path;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

@Component
@StepScope
public class DocumentSplitterProcessor implements ItemProcessor<DocumentInstance, DocumentSectionDTO> {

    private final SplitFileService splitFileService;
    Logger logger = LoggerFactory.getLogger(DocumentSplitterProcessor.class);
    @Value("#{jobParameters['skipUnchangedDocs']}")
    protected Boolean skipUnchangedDocs;
    private ProjectAgent projectAgent;
    @PersistenceContext
    private EntityManager entityManager;

    private final AmazonS3 s3;
    private ProjectAgentService projectAgentService;
    private DocumentDigitizationService documentDigitizationService;
    private DownloadService downloadService;
    private GendoxAPIIntegrationService gendoxAPIIntegrationService;
    private CryptographyUtils cryptographyUtils;
    private ApiKeyService apiKeyService;
    private OrganizationWebSiteService organizationWebSiteService;

    private Encoding enc;

    @Autowired
    public DocumentSplitterProcessor(ProjectAgentService projectAgentService,
                                     AmazonS3 s3,
                                     DocumentDigitizationService documentDigitizationService,
                                     DownloadService downloadService,
                                     GendoxAPIIntegrationService gendoxAPIIntegrationService,
                                     CryptographyUtils cryptographyUtils,
                                     ApiKeyService apiKeyService,
                                     OrganizationWebSiteService organizationWebSiteService,
                                     EncodingRegistry encodingRegistry,
                                     SplitFileService splitFileService) {
        this.s3 = s3;
        this.projectAgentService = projectAgentService;
        this.documentDigitizationService = documentDigitizationService;
        this.downloadService = downloadService;
        this.gendoxAPIIntegrationService = gendoxAPIIntegrationService;
        this.cryptographyUtils = cryptographyUtils;
        this.apiKeyService = apiKeyService;
        this.organizationWebSiteService = organizationWebSiteService;

        this.enc = encodingRegistry.getEncodingForModel(ModelType.GPT_4O);
        this.splitFileService = splitFileService;
    }


    // A project run uses the same settings for every document. Integration runs span projects.
    @Value("#{jobParameters['projectId']}")
    void setProjectId(String projectId) {
        if (projectId != null && !JobExecutionParamConstants.ALL_PROJECTS.equals(projectId)) {
            projectAgent = projectAgentService.getAgentByProjectId(UUID.fromString(projectId));
        }
    }

    @Override
    public DocumentSectionDTO process(DocumentInstance instance) throws Exception {
        logger.trace("Start processing document: {}", instance.getId());
        String tempFilePrefix = "splitter-" + UUID.randomUUID();
        Path file = null;

        try {
            boolean apiIntegration = isApiIntegration(instance);
            ProjectAgent agent = projectAgent != null ? projectAgent : projectAgentService.getAgentByDocumentId(instance.getId());
            boolean digitize = !apiIntegration && agent != null && Boolean.TRUE.equals(agent.getAutoDigitization());
            if (!apiIntegration) {
                if (Boolean.TRUE.equals(skipUnchangedDocs) && instance.getDocumentSha256Hash() != null
                        && (digitize || downloadService.isTextFile(downloadService.getFileExtension(instance.getRemoteUrl())))
                        && matchesS3Checksum(instance)) {
                    return null;
                }
                file = downloadService.downloadToTemp(instance.getRemoteUrl(), tempFilePrefix);
            }

            // Digitized text differs on every run, so a digitized document is compared by its original file,
            // before its pages are sent to the LLM
            String fileHash = digitize ? cryptographyUtils.calculateSHA256(file) : null;
            if (fileHash != null && Boolean.TRUE.equals(skipUnchangedDocs) && fileHash.equals(instance.getDocumentSha256Hash())) {
                logger.trace("No changes detected for document {}. Skipping digitization.", instance.getId());
                return null;
            }

            // Step 1: Fetch content
            String fileContent = fetchContent(instance, digitize ? agent : null, file);

            // Step 2: Skip unchanged documents if applicable
            if (!hasDocumentChanged(instance, fileContent, fileHash)) {
                logger.trace("No changes detected for document {}. Skipping processing.", instance.getId());
                return null;
            }

            // Stop JPA/Hibernate from tracking this instance. It will be saved in Writer if updated.
            entityManager.detach(instance);

            // using gpt-4o encoding for token counting - not perfect but good enough approximation for all models
            int totalTokens = enc.countTokens(fileContent);
            instance.setTotalTokens((long)totalTokens);

            // Step 3: Split content into sections
            List<String> contentSections = splitFileService.splitContent(agent, fileContent);

            return new DocumentSectionDTO(instance, contentSections, true);

        } catch (GendoxException e) {
            // Some uploads have no text representation without auto-digitization.
            if ("ERROR_IMAGE_FILE_TYPE".equals(e.getErrorCode()) || "ERROR_UNSUPPORTED_FILE_TYPE".equals(e.getErrorCode())) {
                logger.warn("Skipping unsupported document {}: {}", instance.getId(), e.getMessage());
                return null;
            }
            throw e;
        } finally {
            if (file != null) {
                // the download and the files made from it, such as a DOCX's PDF
                downloadService.deleteTempFiles(tempFilePrefix);
            }
        }
    }

    /**
     * @param digitizingAgent the agent for page-by-page digitization, if enabled
     * @param file     the local copy of a stored document; null for API integration content
     */
    private String fetchContent(DocumentInstance instance, @Nullable ProjectAgent digitizingAgent, @Nullable Path file) throws GendoxException, Exception {
        if (isApiIntegration(instance)) {
            UUID organizationId = instance.getOrganizationId();
            String domain = instance.getRemoteUrl();
            OrganizationWebSite organizationWebSite = organizationWebSiteService.getOrganizationWebSite(organizationId, domain);

            if (organizationWebSite == null) {
                logger.error("No matching OrganizationWebSite found for Organization ID: {}, Domain: {}", organizationId, domain);
                throw new GendoxException(
                        "ORGANIZATION_WEBSITE_NOT_FOUND",
                        "No matching OrganizationWebSite found with the specified criteria",
                        HttpStatus.NOT_FOUND
                );
            }

            ApiKey apiKey = apiKeyService.getById(organizationWebSite.getApiKeyId());
            ContentDTO contentDTO = gendoxAPIIntegrationService.getContentById(instance.getRemoteUrl(), apiKey.getApiKey());
            instance.setExternalUrl(contentDTO.getSource());
            return contentDTO.getContent();
        }

        // Pass it from LLM if the AutoDigitization is enabled for the project, basically the same code as the Digitization Task
        if (digitizingAgent != null) {
            return documentDigitizationService.digitizeDocumentToText(
                    instance,
                    digitizingAgent.getProject(),
                    DocumentDigitizationService.DEFAULT_DIGITIZATION_PROMPT,
                    file);
        }

        return downloadService.readDocumentContent(instance.getRemoteUrl(), file);
    }

    private static boolean isApiIntegration(DocumentInstance instance) {
        return "API_INTEGRATION_FILE".equals(instance.getFileType().getName());
    }

    /** Only compare byte hashes. A PDF parsed as text is hashed after extraction, and an ETag is not SHA-256. */
    private boolean matchesS3Checksum(DocumentInstance instance) {
        String url = instance.getRemoteUrl();
        if (!url.startsWith("s3://") || url.contains("?") || url.contains("#") || url.contains("%")) {
            return false;
        }
        int slash = url.indexOf('/', 5);
        if (slash < 0) {
            return false;
        }
        var request = new GetObjectMetadataRequest(url.substring(5, slash), url.substring(slash + 1));
        request.putCustomRequestHeader("x-amz-checksum-mode", "ENABLED");
        try {
            Object value = s3.getObjectMetadata(request).getRawMetadataValue("x-amz-checksum-sha256");
            // Multipart checksums have a part-count suffix and cannot match the digest of the complete file.
            return value instanceof String hash && hash.length() == 44
                    && HexFormat.of().formatHex(Base64.getDecoder().decode(hash)).equals(instance.getDocumentSha256Hash());
        } catch (AmazonClientException | IllegalArgumentException e) {
            logger.debug("Checksum unavailable for document {}, verifying downloaded bytes", instance.getId(), e);
            return false;
        }
    }

    /**
     * @param fileHash the original file's hash, used instead of the content's when given
     */
    private boolean hasDocumentChanged(DocumentInstance instance, String fileContent, @Nullable String fileHash) throws GendoxException, Exception {
        if (Boolean.TRUE.equals(skipUnchangedDocs)) {
            String newHash = fileHash != null ? fileHash : cryptographyUtils.calculateSHA256(fileContent);
            if (newHash.equals(instance.getDocumentSha256Hash())) {
                return false; // No changes detected
            }
            instance.setDocumentSha256Hash(newHash); // Update the hash
        }
        return true;
    }


}

