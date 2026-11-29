package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webScrape.WebPageContentDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webScrape.WebScrapeTargetDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webSearch.WebSearchResultDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.AuditLogsService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.OrganizationConnectorService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webScrapeIntegration.utils.constants.FirecrawlConfig;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.WebScrapeProviderUtils;
import org.jetbrains.annotations.Nullable;
import org.springframework.cache.Cache;
import org.springframework.cache.CacheManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Web search for the rest of Gendox: picks the engine by name, uses the organization's own key when it has
 * a connector and Gendox's otherwise, and counts every search in the audit log. Also reads one page, with
 * Firecrawl for now: readPage and canReadPages are the only places to change for another reader.
 */
@Service
public class WebSearchService {

    public static final String AUDIT_LOG_TYPE = "WEB_SEARCH";
    public static final String PAGE_READ_AUDIT_LOG_TYPE = "WEB_PAGE_READ";
    static final String PAGE_CACHE = "webPages";

    private final Map<String, WebSearchProvider> providers;
    private final OrganizationConnectorService organizationConnectorService;
    private final AuditLogsService auditLogsService;
    private final WebScrapeProviderUtils webScrapeProviderUtils;
    private final CacheManager cacheManager;

    public WebSearchService(List<WebSearchProvider> providers,
                            OrganizationConnectorService organizationConnectorService,
                            AuditLogsService auditLogsService,
                            WebScrapeProviderUtils webScrapeProviderUtils,
                            CacheManager cacheManager) {
        this.providers = providers.stream().collect(Collectors.toMap(WebSearchProvider::getName, Function.identity()));
        this.organizationConnectorService = organizationConnectorService;
        this.auditLogsService = auditLogsService;
        this.webScrapeProviderUtils = webScrapeProviderUtils;
        this.cacheManager = cacheManager;
    }

    public Set<String> getProviderNames() {
        return providers.keySet();
    }

    /** Whether the engine exists and there is a key to call it with. */
    public boolean isAvailable(UUID organizationId, @Nullable String providerName) throws GendoxException {
        WebSearchProvider provider = providers.get(providerName);
        return provider != null && resolveApiKey(organizationId, provider) != null;
    }

    public List<WebSearchResultDTO> search(UUID organizationId, UUID projectId, String providerName,
                                           String query, int maxResults) throws GendoxException {
        WebSearchProvider provider = providers.get(providerName);
        String apiKey = provider == null ? null : resolveApiKey(organizationId, provider);
        if (apiKey == null) {
            throw new GendoxException("WEB_SEARCH_NOT_AVAILABLE",
                    "Web search with " + providerName + " is not set up. Add an API key in Connected services.",
                    HttpStatus.BAD_REQUEST);
        }
        List<WebSearchResultDTO> results = provider.search(query, maxResults, apiKey);
        auditLogsService.createAuditLog(organizationId, projectId, AUDIT_LOG_TYPE, 1L);
        return results;
    }

    /** Whether there is a key to read pages with. */
    public boolean canReadPages(UUID organizationId) throws GendoxException {
        try {
            webScrapeProviderUtils.resolveApiKey(organizationId);
            return true;
        } catch (GendoxException e) {
            if ("WEB_SCRAPE_API_KEY_NOT_FOUND".equals(e.getErrorCode())) {
                return false;
            }
            throw e;
        }
    }

    /**
     * One page as Markdown, with Firecrawl's scrape and the key Firecrawl uses for websites. A fresh read always
     * fetches the page, also past Firecrawl's own cache, and keeps the copy for a while (spring.cache): the other
     * reads use that copy when there is one, so reading more of a page is not paid for again.
     */
    public WebPageContentDTO readPage(UUID organizationId, UUID projectId, String url, boolean fresh) throws GendoxException {
        Cache pages = cacheManager.getCache(PAGE_CACHE);
        String key = organizationId + " " + url;
        WebPageContentDTO page = fresh ? null : pages.get(key, WebPageContentDTO.class);
        if (page != null) {
            return page;
        }
        page = webScrapeProviderUtils.getProvider(FirecrawlConfig.PROVIDER_NAME).scrape(WebScrapeTargetDTO.builder()
                .apiKey(webScrapeProviderUtils.resolveApiKey(organizationId))
                .maxAge(0L)
                .build(), url);
        auditLogsService.createAuditLog(organizationId, projectId, PAGE_READ_AUDIT_LOG_TYPE, 1L);
        pages.put(key, page);
        return page;
    }

    @Nullable
    private String resolveApiKey(UUID organizationId, WebSearchProvider provider) throws GendoxException {
        String apiKey = provider.getConnectorType() == null ? null
                : organizationConnectorService.getActiveApiKey(organizationId, provider.getConnectorType());
        if (apiKey == null) {
            apiKey = provider.getPlatformApiKey();
        }
        return apiKey == null || apiKey.isBlank() ? null : apiKey;
    }
}
