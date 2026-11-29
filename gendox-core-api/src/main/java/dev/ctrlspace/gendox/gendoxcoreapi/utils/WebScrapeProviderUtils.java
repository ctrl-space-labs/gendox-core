package dev.ctrlspace.gendox.gendoxcoreapi.utils;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.services.OrganizationConnectorService;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webScrapeIntegration.WebScrapeProvider;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.ConnectorTypesConstants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.UUID;

@Component
public class WebScrapeProviderUtils {

    private final List<WebScrapeProvider> webScrapeProviders;
    private OrganizationConnectorService organizationConnectorService;
    private String platformApiKey;



    @Autowired
    public WebScrapeProviderUtils(List<WebScrapeProvider> webScrapeProviders,
                                  OrganizationConnectorService organizationConnectorService,
                                  @Value("${gendox.integrations.web-scrape.firecrawl.api-key:}") String platformApiKey) {
        this.webScrapeProviders = webScrapeProviders;
        this.organizationConnectorService = organizationConnectorService;
        this.platformApiKey = platformApiKey;
    }

    public WebScrapeProvider getProvider(String providerName) throws GendoxException {
        for (WebScrapeProvider provider : webScrapeProviders) {
            if (provider.supports(providerName)) {
                return provider;
            }
        }
        throw new GendoxException(
                "WEB_SCRAPE_PROVIDER_NOT_SUPPORTED",
                "Web scrape provider not supported: " + providerName,
                HttpStatus.BAD_REQUEST);
    }

    public String resolveApiKey(UUID organizationId) throws GendoxException {
        String organizationApiKey = organizationConnectorService.getActiveApiKey(
                organizationId, ConnectorTypesConstants.WEB_SCRAPE_FIRECRAWL);

        if (organizationApiKey != null) {
            return organizationApiKey;
        }

        if (platformApiKey == null || platformApiKey.isBlank()) {
            throw new GendoxException("WEB_SCRAPE_API_KEY_NOT_FOUND",
                    "No web scrape API key is set. Add one in Connected services."
            , HttpStatus.INTERNAL_SERVER_ERROR);
        }

        return platformApiKey;
    }
}
