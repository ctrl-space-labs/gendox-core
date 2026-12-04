package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.converters.OrganizationWebSiteConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ApiKey;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Integration;
import dev.ctrlspace.gendox.gendoxcoreapi.model.OrganizationWebSite;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.*;
import dev.ctrlspace.gendox.gendoxcoreapi.repositories.OrganizationWebSiteRepository;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.WebScrapeIntegrationUpdateService;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.DocumentUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webScrapeIntegration.utils.constants.FirecrawlConfig;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.IntegrationTypesConstants;
import jakarta.transaction.Transactional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;

@Service
public class OrganizationWebSiteService {
    Logger logger = LoggerFactory.getLogger(OrganizationWebSiteService.class);
    private OrganizationWebSiteRepository organizationWebSiteRepository;
    private OrganizationWebSiteConverter organizationWebSiteConverter;
    private ApiKeyService apiKeyService;
    private IntegrationService integrationService;
    private DocumentUtils documentUtils;
    private SubscriptionValidationService subscriptionValidationService;
    private WebScrapeIntegrationUpdateService webScrapeIntegrationUpdateService;
    private ProjectService projectService;

    @Autowired
    public OrganizationWebSiteService(OrganizationWebSiteRepository organizationWebSiteRepository,
                                      OrganizationWebSiteConverter organizationWebSiteConverter,
                                      ApiKeyService apiKeyService,
                                      IntegrationService integrationService,
                                      DocumentUtils documentUtils,
                                      SubscriptionValidationService subscriptionValidationService,
                                      WebScrapeIntegrationUpdateService webScrapeIntegrationUpdateService,
                                      ProjectService projectService) {
        this.organizationWebSiteRepository = organizationWebSiteRepository;
        this.organizationWebSiteConverter = organizationWebSiteConverter;
        this.apiKeyService = apiKeyService;
        this.integrationService = integrationService;
        this.documentUtils = documentUtils;
        this.subscriptionValidationService = subscriptionValidationService;
        this.webScrapeIntegrationUpdateService = webScrapeIntegrationUpdateService;
        this.projectService = projectService;
    }

    public OrganizationWebSite getById(UUID id) {
        return organizationWebSiteRepository.findById(id).orElse(null);
    }

    public List<OrganizationWebSite> getAllByOrganizationId(UUID organizationId) {
        return organizationWebSiteRepository.findAllByOrganizationId(organizationId);
    }

    public OrganizationWebSite getByIntegrationId(UUID integrationId) {
        return organizationWebSiteRepository.findByIntegrationId(integrationId).orElse(null);
    }

    public OrganizationWebSite getOrganizationWebSite(UUID organizationId, String domain) throws GendoxException {
        String baseDomain = documentUtils.extractBaseDomain(domain);
        return organizationWebSiteRepository.findMatchingOrganizationWebSite(organizationId, baseDomain).orElse(null);
    }

    @Transactional(rollbackOn = Exception.class)
    public OrganizationWebSite integrateOrganizationWebSite(UUID organizationId, WebsiteIntegrationDTO websiteIntegrationDTO) throws GendoxException {
        // never the whole DTO: it carries the site's API key
        logger.info("Integrating OrganizationWebSite for Organization ID: {}, domain: {}, context path: {}",
                organizationId, websiteIntegrationDTO.getDomain(), websiteIntegrationDTO.getContextPath());
        // Validate API Key
        ApiKey apiKey = validateApiKey(organizationId, websiteIntegrationDTO.getApiKey().getApiKey());

        // Fetch or Create Organization WebSite
        OrganizationWebSite organizationWebSite = getOrCreateOrganizationWebSite(organizationId, websiteIntegrationDTO, apiKey);

        // Handle Integration Logic and Update Organization WebSite
        Integration integration = integrationService.handleIntegrationLogic(organizationId, organizationWebSite, websiteIntegrationDTO);
        return updateOrganizationWebSite(organizationWebSite, apiKey, integration);
    }

    /**
     * A website Gendox reads by crawling it. Creates the integration and the website row
     * together, so a crawl source appears in the same list as every other website.
     */
    @Transactional(rollbackOn = Exception.class)
    public OrganizationWebSite createWebScrapeSource(UUID organizationId, WebScrapeSourceDTO sourceDTO) throws GendoxException {

        if (sourceDTO.getProjectId() == null) {
            throw new GendoxException("PROJECT_ID_REQUIRED",
                    "A target project is required: it is where the scraped pages become documents",
                    HttpStatus.BAD_REQUEST);
        }

        projectService.validateProjectsBelongToOrganization(List.of(sourceDTO.getProjectId()), organizationId);

        if (!subscriptionValidationService.canUseWebScrape(organizationId)) {
            throw new GendoxException("WEB_SCRAPE_NOT_IN_PLAN",
                    "Web scraping is not included in the plan of organization " + organizationId,
                    HttpStatus.FORBIDDEN);
        }

        // one website, one content source: a site that already pushes through the plugin
        // must not also be crawled, or the same page becomes two documents
        OrganizationWebSite existing = getOrganizationWebSite(organizationId, sourceDTO.getUrl());
        if (existing != null && existing.getIntegrationId() != null) {
            throw new GendoxException("WEBSITE_ALREADY_HAS_SOURCE",
                    "This website already sends content to Gendox through another integration",
                    HttpStatus.CONFLICT);
        }

        IntegrationDTO integrationDTO = integrationService.toWebScrapeIntegrationDTO(
                organizationId, sourceDTO.getProjectId(), sourceDTO.getUrl(), sourceDTO.getRunIntervalMinutes());
        Integration integration = integrationService.createIntegration(integrationDTO);

        OrganizationWebSite webSite;
        if (existing != null) {
            // an embed-only row gains a content source, keeping the name the user gave it
            existing.setIntegrationId(integration.getId());
            webSite = organizationWebSiteRepository.save(existing);
        } else {
            String domain = documentUtils.extractBaseDomain(sourceDTO.getUrl());
            String name = (sourceDTO.getName() == null || sourceDTO.getName().isBlank())
                    ? domain
                    : sourceDTO.getName();

            webSite = createOrganizationWebSite(OrganizationWebSiteDTO.builder()
                    .organizationId(organizationId)
                    .name(name)
                    .url(domain)
                    .integrationId(integration.getId())
                    .build(), organizationId);
        }

        webScrapeIntegrationUpdateService.updateSchedule(integration, WebScrapeScheduleDTO.builder()
                .crawlPageLimit(sourceDTO.getCrawlPageLimit())
                .provider(sourceDTO.getProvider() == null
                        ? FirecrawlConfig.PROVIDER_NAME
                        : sourceDTO.getProvider())
                .build());

        return webSite;
    }

    private ApiKey validateApiKey(UUID organizationId, String apiKeyValue) throws GendoxException {
        ApiKey apiKey = apiKeyService.validateApiKey(apiKeyValue);
        if (!organizationId.equals(apiKey.getOrganizationId())) {
            logger.error("Organization mismatch: API Key belongs to Organization ID: {}, but provided Organization ID is: {}", apiKey.getOrganizationId(), organizationId);
            throw new GendoxException(
                    "ORGANIZATION_MISMATCH",
                    "The API key does not belong to the specified organization",
                    HttpStatus.FORBIDDEN
            );
        }
        return apiKey;
    }

    private OrganizationWebSite getOrCreateOrganizationWebSite(UUID organizationId, WebsiteIntegrationDTO websiteIntegrationDTO, ApiKey apiKey) throws GendoxException {
        OrganizationWebSite organizationWebSite = getOrganizationWebSite(organizationId, websiteIntegrationDTO.getDomain());
        if (organizationWebSite == null) {
            IntegrationDTO integrationDTO = integrationService.toApiIntegrationDTO(organizationId, websiteIntegrationDTO);
            Integration integration = integrationService.createIntegration(integrationDTO);

            OrganizationWebSiteDTO organizationWebSiteDTO = OrganizationWebSiteDTO.builder()
                    .organizationId(organizationId)
                    .url(websiteIntegrationDTO.getDomain())
                    .name(websiteIntegrationDTO.getDomain())
                    .apiKeyId(apiKey.getId())
                    .integrationId(integration.getId())
                    .build();

            organizationWebSite = createOrganizationWebSite(organizationWebSiteDTO, organizationId);
        }
        return organizationWebSite;
    }


    public OrganizationWebSite createOrganizationWebSite(OrganizationWebSiteDTO organizationWebSiteDTO, UUID organizationId) throws GendoxException {
        logger.info("Creating OrganizationWebSite for Organization ID: {}", organizationId);//

        if (!subscriptionValidationService.canCreateWebsite(organizationId)) {
            throw new GendoxException("MAX_WEBSITES_REACHED", "Maximum number of websites reached for this organization", HttpStatus.BAD_REQUEST);
        }

        OrganizationWebSite organizationWebSite = organizationWebSiteConverter.toEntity(organizationWebSiteDTO);
        // the organization is the one the caller was authorised against, never the one the body carries
        organizationWebSite.setOrganizationId(organizationId);
        return organizationWebSiteRepository.save(organizationWebSite);
    }


    /**
     * Only the name and the url are writable here. The integration and the api key
     * a website was given belong to whatever set them up, and renaming must not be
     * able to detach them.
     * <p>
     * The website is looked up through the organization in the path, so an id that
     * belongs to another organization answers 404 instead of confirming it exists —
     * and an id that exists nowhere answers the same, instead of the silent null
     * this returned before.
     */
    public OrganizationWebSite updateOrganizationWebSite(UUID organizationId, UUID id,
                                                         OrganizationWebSiteDTO organizationWebSiteDTO)
            throws GendoxException {

        OrganizationWebSite existingOrganizationWebSite = organizationWebSiteRepository.findById(id)
                .filter(website -> organizationId.equals(website.getOrganizationId()))
                .orElseThrow(() -> new GendoxException("WEBSITE_NOT_FOUND",
                        "Website not found with id: " + id, HttpStatus.NOT_FOUND));

        existingOrganizationWebSite.setUrl(organizationWebSiteDTO.getUrl());
        existingOrganizationWebSite.setName(organizationWebSiteDTO.getName());

        return organizationWebSiteRepository.save(existingOrganizationWebSite);
    }

    public OrganizationWebSite updateOrganizationWebSite(OrganizationWebSite organizationWebSite, ApiKey apiKey, Integration integration) {
        logger.info("Updating OrganizationWebSite ID: {}", organizationWebSite.getId());
        if (!apiKey.getId().equals(organizationWebSite.getApiKeyId()) ||
                !integration.getId().equals(organizationWebSite.getIntegrationId())) {

            organizationWebSite.setApiKeyId(apiKey.getId());
            organizationWebSite.setIntegrationId(integration.getId());
            organizationWebSite = organizationWebSiteRepository.save(organizationWebSite);
        }

        return organizationWebSite;
    }

    /**
     * Takes the content source off a website without removing the website. The row says the
     * domain is known to this organization — its widget's origin, the key it pushes with —
     * and that stays true once the content stops arriving.
     */
    public void unlinkIntegration(UUID integrationId) {
        organizationWebSiteRepository.findByIntegrationId(integrationId).ifPresent(website -> {
            website.setIntegrationId(null);
            organizationWebSiteRepository.save(website);
        });
    }

    /**
     * Deleting the website row used to leave a crawl source behind: the integration
     * kept its schedule and kept fetching pages, with nothing on any screen showing
     * that it still existed. A source that was created together with its row is now
     * removed together with it.
     * <p>
     * The website is looked up through the organization in the path, so an id that
     * belongs to another organization answers 404 instead of confirming it exists.
     */
    @Transactional(rollbackOn = Exception.class)
    public void deleteOrganizationWebSite(UUID organizationId, UUID id) throws GendoxException {
        OrganizationWebSite organizationWebSite = organizationWebSiteRepository.findById(id)
                .filter(website -> organizationId.equals(website.getOrganizationId()))
                .orElseThrow(() -> new GendoxException("WEBSITE_NOT_FOUND",
                        "Website not found with id: " + id, HttpStatus.NOT_FOUND));

        UUID integrationId = organizationWebSite.getIntegrationId();
        boolean isCrawlSource = integrationId != null
                && IntegrationTypesConstants.WEB_SCRAPE_INTEGRATION.equals(
                integrationService.getIntegrationById(integrationId)
                        .getIntegrationType().getName());

        // the row holds the foreign key to the integration, so it goes first
        organizationWebSiteRepository.deleteById(id);

        if (isCrawlSource) {
            webScrapeIntegrationUpdateService.deleteSource(integrationId);
        }
    }

}
