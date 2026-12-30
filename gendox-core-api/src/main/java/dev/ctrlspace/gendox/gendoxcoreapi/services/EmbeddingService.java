package dev.ctrlspace.gendox.gendoxcoreapi.services;

import tools.jackson.databind.node.ObjectNode;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.EncodingRegistry;
import com.knuddels.jtokkit.api.ModelType;
import dev.ctrlspace.gendox.authentication.GCloudAuthenticationService;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.AiModelMessage;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.EmbeddingMessage;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.EmbeddingResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.AiModelEmbeddingConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.DocumentInstanceSectionWithDocumentConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.SearchResultConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.*;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.DocumentInstanceSectionDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.SectionDistanceDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.SearchResult;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.tools.ToolFunctionCall;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.*;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.AiModelUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CryptographyUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.ModelEndpointValidator;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.tools.AiToolUtils;
import dev.ctrlspace.gendox.provenAi.utils.ProvenAiService;
import io.micrometer.observation.annotation.Observed;
import jakarta.transaction.Transactional;
import org.jetbrains.annotations.NotNull;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Lazy;
import org.springframework.data.domain.Pageable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import javax.annotation.Nullable;
import java.io.IOException;
import java.security.NoSuchAlgorithmException;
import java.util.*;
import java.util.stream.Collectors;

@Service
public class EmbeddingService {

    private static final Logger logger = LoggerFactory.getLogger(EmbeddingService.class);

    private EmbeddingRepository embeddingRepository;
    private AuditLogsRepository auditLogsRepository;
    private EmbeddingGroupRepository embeddingGroupRepository;
    private TypeService typeService;
    private AiModelEmbeddingConverter aiModelEmbeddingConverter;
    private DocumentSectionService documentSectionService;
    private AiModelUtils aiModelUtils;
    private ProvenAiService provenAiService;
    private SearchResultConverter searchResultConverter;
    private DocumentInstanceSectionWithDocumentConverter documentInstanceSectionWithDocumentConverter;
    private ProjectAgentService projectAgentService;
    private OrganizationModelKeyService organizationModelKeyService;
    private AuditLogsService auditLogsService;
    private CryptographyUtils cryptographyUtils;
    private EncodingRegistry encodingRegistry;
    private GCloudAuthenticationService gCloudAuthenticationService;
    private ModelEndpointValidator modelEndpointValidator;

    private RerankService rerankService;

    @Value("${proven-ai.enabled}")
    private Boolean provenAiEnabled;

    // TODO update this value based on the selected embedding model
    private final int MAX_EMBEDDING_TOKENS = 8000; // Maximum tokens for an embedding request

    @Autowired
    public EmbeddingService(
            EmbeddingRepository embeddingRepository,
            AuditLogsRepository auditLogsRepository,
            EmbeddingGroupRepository embeddingGroupRepository,
            TypeService typeService,
            DocumentSectionService documentSectionService,
            AiModelEmbeddingConverter aiModelEmbeddingConverter,
            AiModelUtils aiModelUtils,
            ProjectAgentService projectAgentService,
            ProvenAiService provenAiService,
            DocumentInstanceSectionWithDocumentConverter documentInstanceSectionWithDocumentConverter,
            SearchResultConverter searchResultConverter,
            OrganizationModelKeyService organizationModelKeyService,
            AuditLogsService auditLogsService,
            CryptographyUtils cryptographyUtils,
            RerankService rerankService,
            EncodingRegistry encodingRegistry,
            GCloudAuthenticationService gCloudAuthenticationService,
            ModelEndpointValidator modelEndpointValidator) {
        this.embeddingRepository = embeddingRepository;
        this.auditLogsRepository = auditLogsRepository;
        this.embeddingGroupRepository = embeddingGroupRepository;
        this.typeService = typeService;
        this.documentSectionService = documentSectionService;
        this.aiModelUtils = aiModelUtils;
        this.aiModelEmbeddingConverter = aiModelEmbeddingConverter;
        this.provenAiService = provenAiService;
        this.documentInstanceSectionWithDocumentConverter = documentInstanceSectionWithDocumentConverter;
        this.searchResultConverter = searchResultConverter;
        this.projectAgentService = projectAgentService;
        this.organizationModelKeyService = organizationModelKeyService;
        this.auditLogsService = auditLogsService;
        this.cryptographyUtils = cryptographyUtils;
        this.rerankService = rerankService;
        this.encodingRegistry = encodingRegistry;
        this.gCloudAuthenticationService = gCloudAuthenticationService;
        this.modelEndpointValidator = modelEndpointValidator;
    }

    public Embedding createEmbedding(Embedding embedding) throws GendoxException {

        if (embedding.getId() != null) {
            throw new GendoxException("NEW_EMBEDDING_ID_IS_NOT_NULL", "Embedding id must be null", HttpStatus.BAD_REQUEST);
        }
        embedding.setId(UUID.randomUUID());


        embedding = embeddingRepository.save(embedding);
        return embedding;

    }

    private Optional<EmbeddingGroup> groupForUpdate(UUID projectId, UUID sectionId, UUID messageId) {
        if (sectionId != null) {
            embeddingGroupRepository.lockSection(sectionId, projectId)
                    .orElseThrow(() -> new IllegalStateException("Section no longer belongs to project: " + sectionId));
        }
        return embeddingGroupRepository.findBySectionIdOrMessageId(sectionId, messageId);
    }

    /** Batch writers have no need for the old vector, or for a managed copy of the new one. */
    @Transactional(rollbackOn = GendoxException.class)
    public void saveSectionEmbedding(EmbeddingResponse response, UUID projectId, UUID sectionId, UUID modelId,
                                     UUID organizationId, String hash) throws GendoxException {
        if (embeddingGroupRepository.lockSection(sectionId, projectId).isEmpty()) {
            logger.info("Section {} was deleted during training, skipping it", sectionId);
            return;
        }
        var existing = embeddingGroupRepository.findBySectionIdOrMessageId(sectionId, null);
        if (existing.isEmpty()) {
            insertEmbedding(response, projectId, null, sectionId, modelId, organizationId, hash);
            return;
        }

        EmbeddingGroup group = existing.get();
        saveGroup(group, response, modelId, hash);
        embeddingGroupRepository.flush(); // Apply the same audit user to both rows.
        String vector = response.getData().get(0).getEmbedding().toString();
        if (embeddingRepository.updateSectionVector(group.getEmbeddingId(), sectionId, projectId, organizationId,
                vector, modelId, group.getUpdatedBy()) != 1) {
            throw new IllegalStateException("Missing embedding for section " + sectionId);
        }
    }

    @Transactional(rollbackOn = GendoxException.class)
    public Embedding upsertEmbeddingForText(EmbeddingResponse response, UUID projectId, @Nullable UUID messageId,
                                            @Nullable UUID sectionId, UUID modelId, UUID organizationId,
                                            String hash) throws GendoxException {
        var existing = groupForUpdate(projectId, sectionId, messageId);
        if (existing.isEmpty()) {
            return insertEmbedding(response, projectId, messageId, sectionId, modelId, organizationId, hash);
        }

        EmbeddingGroup group = existing.get();
        Embedding embedding = embeddingRepository.findById(group.getEmbeddingId()).orElseThrow();
        embedding.setEmbeddingVector(response.getData().get(0).getEmbedding());
        embedding.setSemanticSearchModelId(modelId);
        embeddingRepository.save(embedding);
        saveGroup(group, response, modelId, hash);
        return embedding;
    }

    private Embedding insertEmbedding(EmbeddingResponse response, UUID projectId, UUID messageId, UUID sectionId,
                                      UUID modelId, UUID organizationId, String hash) throws GendoxException {
        Embedding embedding = aiModelEmbeddingConverter.toEntity(response);
        embedding.setSemanticSearchModelId(modelId);
        embedding.setProjectId(projectId);
        embedding.setOrganizationId(organizationId);
        embedding.setSectionId(sectionId);
        embedding.setMessageId(messageId);
        embedding = createEmbedding(embedding);

        EmbeddingGroup group = new EmbeddingGroup();
        group.setId(UUID.randomUUID());
        group.setEmbeddingId(embedding.getId());
        group.setSectionId(sectionId);
        group.setMessageId(messageId);
        saveGroup(group, response, modelId, hash);
        return embedding;
    }

    private void saveGroup(EmbeddingGroup group, EmbeddingResponse response, UUID modelId, String hash) throws GendoxException {
        group.setSemanticSearchModelId(modelId);
        group.setTokenCount((double) response.getUsage().getTotalTokens());
        group.setGroupingStrategyType(typeService.getGroupingTypeByName("SIMPLE_SECTION").getId());
        group.setEmbeddingSha256Hash(hash);
        embeddingGroupRepository.save(group);
    }

    public EmbeddingResponse getEmbeddingForMessage(ProjectAgent agent, String value, AiModel aiModel) throws GendoxException {
        return this.getEmbeddingForMessage(agent, Arrays.asList(value), aiModel);
    }


    public EmbeddingResponse getEmbeddingForMessage(ProjectAgent agent, List<String> value, AiModel aiModel) throws GendoxException {
        EmbeddingMessage embeddingMessage = new EmbeddingMessage();
        embeddingMessage.setMessages(value);
        return this.getEmbeddingForMessage(agent, embeddingMessage, aiModel);
    }

    @Observed(name = "EmbeddingService.getEmbeddingForMessage",
            contextualName = "EmbeddingService#getEmbeddingForMessage")
    private EmbeddingResponse getEmbeddingForMessage(ProjectAgent agent, EmbeddingMessage embeddingMessage, AiModel aiModel) throws GendoxException {
        String apiKey = this.getApiKey(agent, "SEMANTIC_SEARCH_MODEL");
        EmbeddingResponse embeddingResponse = aiModelUtils.askEmbedding(embeddingMessage, aiModel, apiKey);

        Type embeddingType = typeService.getAuditLogTypeByName("EMBEDDING_RESPONSE");
        AuditLogs auditLogs = auditLogsService.createDefaultAuditLogs(embeddingType);
        auditLogs.setTokenCount((long) embeddingResponse.getUsage().getTotalTokens());
        auditLogs.setAiModelId(aiModel.getId());
        auditLogs.setOrganizationId(agent.getProject().getOrganizationId());
        auditLogs.setProjectId(agent.getProject().getId());
        auditLogsService.saveAuditLogs(auditLogs);

        return embeddingResponse;
    }

    public String getApiKey(ProjectAgent agent, String aiModelType) throws GendoxException {
        AiModel model = organizationModelKeyService.getAgentModelByType(agent, aiModelType);
        return getApiKey(agent.getProject().getOrganizationId(), model);
    }

    /**
     * Resolves the API key for the given organization and model (e.g. when using an overridden completion model).
     * Use this when the model is not the agent's default for the type (e.g. completion model overridden at runtime).
     */
    public String getApiKey(UUID organizationId, AiModel model) throws GendoxException {
        // An organization's own model: only that organization's key, only to an endpoint that passes the check
        // now (its address may have changed since it was saved), and an empty one if it has none.
        if (model.getOrganizationId() != null) {
            if (!model.getOrganizationId().equals(organizationId)) {
                throw new GendoxException("AI_MODEL_NOT_FOUND", "AI Model not found", HttpStatus.NOT_FOUND);
            }
            modelEndpointValidator.validate(model.getUrl());
            OrganizationModelProviderKey ownKey = organizationModelKeyService.getKeyForModel(organizationId, model);
            if (ownKey != null) {
                return ownKey.getKey();
            }
            // Vertex models run on Gendox's service account, as before #597
            AiModelProvider provider = model.getAiModelProvider();
            if ("VERTEX_AI".equals(provider.getName()) && provider.getOrganizationId() == null) {
                return gCloudAuthenticationService.getClientToken();
            }
            return "";
        }
        OrganizationModelProviderKey organizationModelProviderKey = organizationModelKeyService.getKeyForModel(organizationId, model);
        String rawKey;
        if (organizationModelProviderKey != null) {
            logger.debug("Using OrganizationModelProviderKey ID: {}", organizationModelProviderKey.getId());
            rawKey = organizationModelProviderKey.getKey();
        } else {
            logger.debug("Using default API key for organization: {} and model: {}", organizationId, model.getModel());
            rawKey = organizationModelKeyService.getDefaultKeyForModel(organizationId, model);

            // OAuth2 authentication token requires special handling
            // TODO generalize to get the GCP secret per organization, this will require GCloudAuthenticationService to cache GoogleCredentials per organization
            if ("VERTEX_AI".equals(model.getAiModelProvider().getName())) {
                rawKey = gCloudAuthenticationService.getClientToken();
            }
        }
        return rawKey;
    }


    public void deleteEmbeddings(List<Embedding> embeddings) throws GendoxException {
        embeddingRepository.deleteAll(embeddings);

    }

    public void deleteEmbedding(UUID embeddingId) throws GendoxException {
        embeddingRepository.deleteById(embeddingId);
    }

    public void deleteEmbeddingGroup(UUID embeddingGroupId) throws GendoxException {
        embeddingGroupRepository.deleteById(embeddingGroupId);
    }

    public void deleteEmbeddingGroupsBySection(UUID sectionId) throws GendoxException {
        List<EmbeddingGroup> embeddingGroups = embeddingGroupRepository.findBySectionId(sectionId);

        List<UUID> embeddingGroupIds = embeddingGroups.stream().map(emb -> emb.getId()).collect(Collectors.toList());
        List<UUID> embeddingIds = embeddingGroups.stream().map(emb -> emb.getEmbeddingId()).collect(Collectors.toList());

        embeddingGroupRepository.deleteAllById(embeddingGroupIds);
        embeddingRepository.deleteAllById(embeddingIds);
    }

    @Transactional
    public void deleteEmbeddingGroupsByDocumentId(UUID documentIds) throws GendoxException {
        if (documentIds == null) {
            return;
        }

        embeddingGroupRepository.deleteGroupsAndEmbeddingsByDocumentId(documentIds);
    }

    /**
     * Get an Embedding and returns the nearest Embeddings for this specific project
     *
     * @param embedding
     * @param projectId
     * @param pageRequest
     * @return
     * @throws GendoxException
     */
    public List<SectionDistanceDTO> findNearestEmbeddings(Embedding embedding, UUID projectId, Pageable pageRequest) throws GendoxException, IOException {
        List<SectionDistanceDTO> nearestEmbeddings = new ArrayList<>();

        StringBuilder sb = new StringBuilder("[");
        sb.append(embedding.getEmbeddingVector().stream()
                .map(String::valueOf)
                .collect(Collectors.joining(",")));
        sb.append("]");

        nearestEmbeddings = embeddingRepository.findClosestSectionIdsWithDistance(
                projectId,
                sb.toString(),
                pageRequest.getPageSize(),
                pageRequest.getPageSize() * pageRequest.getPageNumber(),
                embedding.getSemanticSearchModelId());

        return nearestEmbeddings;
    }


    @Observed(name = "EmbeddingService.findClosestSections",
            contextualName = "EmbeddingService#findClosestSections")
    public List<DocumentInstanceSectionDTO> findClosestSections(Message message, Project project, Pageable pageable) throws GendoxException, IOException, NoSuchAlgorithmException {

        return findClosestSectionsByQuery(message.getValue(), message.getId(), project, pageable);
    }

    /**
     * Performs a full semantic search pipeline using the given query string directly. Covers embedding → vector search → ProvenAI enrichment
     * → reranking. Used by {@link dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.AdvancedSearchTool}
     * so the LLM agent can trigger a targeted search at any point in its reasoning loop, and by
     * {@link #findClosestSections} with the message's text.
     *
     * @param searchQuery the text to embed and search with
     * @param messageId   optional ID of the originating message (used for embedding caching); pass {@code null} when called outside a message context
     * @param project     the project whose vector store is searched
     * @param pageable    controls how many nearest neighbours are retrieved
     */
    public List<DocumentInstanceSectionDTO> findClosestSectionsByQuery(String searchQuery, @Nullable UUID messageId, Project project, Pageable pageable) throws GendoxException, IOException, NoSuchAlgorithmException {

        List<DocumentInstanceSectionDTO> sections = findClosestSectionsCore(searchQuery, messageId, project, pageable);

        logger.debug("Base sections found: {}", sections.size());

        // Find more sections from other Projects using ProvenAI if enabled
        if (provenAiEnabled) {
            try {
                logger.info("ProvenAI enabled");
                List<DocumentInstanceSectionDTO> provenAiSections = this.findProvenAiClosestSections(searchQuery, project);
                sections.addAll(provenAiSections);
                logger.debug("ProvenAI sections added");
            } catch (GendoxException e) {
                // swallow exception
                if ("PROVENAI_AGENT_NOT_FOUND".equals(e.getErrorCode())) {
                    logger.debug("ProvenAI agent not found");
                } else {
                    throw e;
                }
            }
        }

        logger.debug("Sections after conversion: {}",
                sections.stream().map(DocumentInstanceSectionDTO::getId).toList());

        // Rerank the sections
        if (project.getProjectAgent().getRerankEnable() && !sections.isEmpty() && searchQuery != null && !searchQuery.isEmpty()) {
            sections = rerankService.rerankSections(project.getProjectAgent(), sections, searchQuery);
            logger.debug("Sections after rerank: {}",
                    sections.stream().map(DocumentInstanceSectionDTO::getId).toList());
        }

        return sections;
    }

    private List<DocumentInstanceSectionDTO> findClosestSectionsCore(String searchQuery, @Nullable UUID messageId, Project project, Pageable pageable) throws GendoxException, IOException, NoSuchAlgorithmException {
        UUID projectId = project.getId();

        Encoding enc = encodingRegistry.getEncodingForModel(ModelType.TEXT_EMBEDDING_3_SMALL);
        int requestTokens = enc.encode(searchQuery).size();

        if (requestTokens > MAX_EMBEDDING_TOKENS) {
            logger.warn("Message exceeds maximum embedding tokens. Request tokens: {}, Max tokens: {}", requestTokens, MAX_EMBEDDING_TOKENS);
            throw new GendoxException("MESSAGE_TOO_LONG_FOR_EMBEDDING", "Message too long to perform semantic search. Enable Advanced Search, or contact the administrator.", HttpStatus.BAD_REQUEST);
        }

        EmbeddingResponse embeddingResponse = getEmbeddingForMessage(project.getProjectAgent(),
                searchQuery,
                project.getProjectAgent().getSemanticSearchModel());

        String searchTextSha256Hash = cryptographyUtils.calculateSHA256(searchQuery);

        Embedding messageEmbedding = upsertEmbeddingForText(embeddingResponse,
                projectId,
                messageId,
                null,
                project.getProjectAgent().getSemanticSearchModel().getId(),
                project.getOrganizationId(),
                searchTextSha256Hash);

        List<SectionDistanceDTO> nearestEmbeddings = findNearestEmbeddings(messageEmbedding, projectId, pageable);

        Map<UUID, Double> sectionsDistances = nearestEmbeddings.stream()
                .collect(Collectors.toMap(SectionDistanceDTO::getSectionsId, SectionDistanceDTO::getDistance, Math::min));

        List<DocumentInstanceSection> allSections = documentSectionService.getSectionsBySectionsIn(projectId, sectionsDistances.keySet());

        return documentInstanceSectionWithDocumentConverter.toDTOs(allSections)
                .stream()
                .peek(sectionDTO -> sectionDTO.setDistanceFromQuestion(sectionsDistances.get(sectionDTO.getId())))
                .peek(sectionDTO -> sectionDTO.setDistanceModelName(project.getProjectAgent().getSemanticSearchModel().getName()))
                .sorted(Comparator.comparing(DocumentInstanceSectionDTO::getDistanceFromQuestion))
                .collect(Collectors.toList());
    }

    public List<DocumentInstanceSectionDTO> findProvenAiClosestSections(String query, Project project) throws GendoxException, IOException {

        ProjectAgent projectAgent = project.getProjectAgent();
        if (projectAgent.getAgentVcJwt() == null) {
            throw new GendoxException("PROVENAI_AGENT_NOT_FOUND", "Agent not found in ProvenAI", HttpStatus.NOT_FOUND);
        }

        logger.debug("Starting search on provenAI");

        List<SearchResult> provenAiSearchResults = provenAiService.search(query, projectAgent);
        List<DocumentInstanceSectionDTO> provenAiSections = new ArrayList<>();
        for (SearchResult searchResult : provenAiSearchResults) {
            DocumentInstanceSectionDTO sectionDTO = searchResultConverter.toDocumentInstanceDTO(searchResult);
            provenAiSections.add(sectionDTO);
        }

        logger.debug("Received provenAI results");

        return provenAiSections;

    }

    public List<EmbeddingGroupRepository.SectionHash> getSectionHashes(List<UUID> sectionIds) {
        return embeddingGroupRepository.findSectionHashes(sectionIds);
    }
}


