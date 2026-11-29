package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webScrape.WebPageContentDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webSearch.WebSearchResultDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.AuditLogsService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.OrganizationConnectorService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webScrapeIntegration.FirecrawlWebScrapeProvider;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CryptographyUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.WebScrapeProviderUtils;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.ConnectorTypesConstants;
import org.junit.jupiter.api.Test;
import org.springframework.cache.concurrent.ConcurrentMapCacheManager;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class WebSearchServiceTest {

    private final UUID organizationId = UUID.randomUUID();
    private final UUID projectId = UUID.randomUUID();
    private final OrganizationConnectorService connectors = mock(OrganizationConnectorService.class);
    private final AuditLogsService auditLogs = mock(AuditLogsService.class);
    private final RestTemplate restTemplate = new RestTemplate();
    private final MockRestServiceServer server = MockRestServiceServer.bindTo(restTemplate).build();

    private WebSearchService service(String perplexityKey, String braveKey) {
        return service(perplexityKey, braveKey, "");
    }

    private WebSearchService service(String perplexityKey, String braveKey, String firecrawlKey) {
        return new WebSearchService(List.of(
                new PerplexityWebSearchProvider(restTemplate, JsonMapper.shared(), "https://perplexity.test", perplexityKey),
                new BraveWebSearchProvider(restTemplate, JsonMapper.shared(), "https://brave.test", braveKey),
                new MockWebSearchProvider()), connectors, auditLogs,
                new WebScrapeProviderUtils(List.of(new FirecrawlWebScrapeProvider(restTemplate, new CryptographyUtils(), "https://firecrawl.test")),
                        connectors, firecrawlKey), new ConcurrentMapCacheManager());
    }

    @Test
    void perplexitySearchesInFastModeWithTheOrganizationsKey_andIsCounted() throws Exception {
        when(connectors.getActiveApiKey(organizationId, ConnectorTypesConstants.WEB_SEARCH_PERPLEXITY)).thenReturn("pplx-org");
        server.expect(requestTo("https://perplexity.test/search"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer pplx-org"))
                .andExpect(jsonPath("$.query").value("gendox"))
                .andExpect(jsonPath("$.max_results").value(5))
                .andExpect(jsonPath("$.search_type").value("fast"))
                .andRespond(withSuccess("""
                        {"id":"1","results":[
                          {"title":"Gendox","url":"https://gendox.dev","snippet":"An AI platform","date":"2026-11-01"},
                          {"title":"Docs","url":"https://docs.gendox.dev","snippet":"How to","last_updated":"2026-10-02"}]}
                        """, MediaType.APPLICATION_JSON));

        List<WebSearchResultDTO> results = service("pplx-platform", "").search(organizationId, projectId, "PERPLEXITY", "gendox", 5);

        assertEquals(List.of(
                new WebSearchResultDTO("Gendox", "https://gendox.dev", "An AI platform", "2026-11-01"),
                new WebSearchResultDTO("Docs", "https://docs.gendox.dev", "How to", "2026-10-02")), results);
        verify(auditLogs).createAuditLog(organizationId, projectId, WebSearchService.AUDIT_LOG_TYPE, 1L);
        server.verify();
    }

    @Test
    void braveSearchesWithGendoxsKeyWhenTheOrganizationHasNone() throws Exception {
        server.expect(requestTo("https://brave.test/web/search?q=gendox%20ai&count=3"))
                .andExpect(method(HttpMethod.GET))
                .andExpect(header("X-Subscription-Token", "brave-platform"))
                .andRespond(withSuccess("""
                        {"web":{"results":[{"title":"Gendox","url":"https://gendox.dev","description":"An AI platform","page_age":"2026-11-01T00:00:00"}]}}
                        """, MediaType.APPLICATION_JSON));

        List<WebSearchResultDTO> results = service("", "brave-platform").search(organizationId, projectId, "BRAVE", "gendox ai", 3);

        assertEquals(List.of(new WebSearchResultDTO("Gendox", "https://gendox.dev", "An AI platform", "2026-11-01T00:00:00")), results);
        server.verify();
    }

    @Test
    void aFreshReadFetchesPastFirecrawlsCache_andALaterSectionUsesTheKeptCopy() throws Exception {
        server.expect(requestTo("https://firecrawl.test/scrape"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Authorization", "Bearer fc-platform"))
                .andExpect(jsonPath("$.url").value("https://gendox.dev"))
                .andExpect(jsonPath("$.maxAge").value(0))
                .andRespond(withSuccess("""
                        {"success":true,"data":{"markdown":"# Gendox","metadata":{"title":"Gendox","sourceUrl":"https://gendox.dev","statusCode":200}}}
                        """, MediaType.APPLICATION_JSON));
        WebSearchService service = service("", "", "fc-platform");

        assertTrue(service.canReadPages(organizationId));
        WebPageContentDTO page = service.readPage(organizationId, projectId, "https://gendox.dev", true);
        // a later section: no second fetch, nothing counted again
        assertSame(page, service.readPage(organizationId, projectId, "https://gendox.dev", false));

        assertEquals("# Gendox", page.getMarkdown());
        assertEquals("Gendox", page.getTitle());
        verify(auditLogs, times(1)).createAuditLog(organizationId, projectId, WebSearchService.PAGE_READ_AUDIT_LOG_TYPE, 1L);
        assertFalse(service("", "").canReadPages(organizationId));
        server.verify();
    }

    @Test
    void aProviderWithoutAKeyIsNotAvailable_andIsNotCalled() throws Exception {
        WebSearchService service = service("", "");

        assertFalse(service.isAvailable(organizationId, "BRAVE"));
        assertFalse(service.isAvailable(organizationId, "UNKNOWN"));
        assertTrue(service.isAvailable(organizationId, "MOCK"));
        GendoxException error = assertThrows(GendoxException.class,
                () -> service.search(organizationId, projectId, "BRAVE", "gendox", 5));
        assertEquals("WEB_SEARCH_NOT_AVAILABLE", error.getErrorCode());
        verifyNoInteractions(auditLogs);
    }
}
