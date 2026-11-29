package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webSearch.WebSearchResultDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.ConnectorTypesConstants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.List;

/**
 * Brave Search API: GET /web/search returns the web results with a description of each page.
 */
@Service
public class BraveWebSearchProvider implements WebSearchProvider {

    public static final String NAME = "BRAVE";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String platformApiKey;

    public BraveWebSearchProvider(RestTemplate restTemplate,
                                  ObjectMapper objectMapper,
                                  @Value("${gendox.integrations.web-search.brave.base-url}") String baseUrl,
                                  @Value("${gendox.integrations.web-search.brave.api-key:}") String platformApiKey) {
        this.restClient = RestClient.create(restTemplate);
        this.objectMapper = objectMapper;
        this.baseUrl = baseUrl;
        this.platformApiKey = platformApiKey;
    }

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getConnectorType() {
        return ConnectorTypesConstants.WEB_SEARCH_BRAVE;
    }

    @Override
    public String getPlatformApiKey() {
        return platformApiKey;
    }

    @Override
    public List<WebSearchResultDTO> search(String query, int maxResults, String apiKey) throws GendoxException {
        String response;
        try {
            response = restClient.get()
                    .uri(baseUrl + "/web/search?q={query}&count={count}", query, maxResults)
                    .header("X-Subscription-Token", apiKey)
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException e) {
            throw new GendoxException("WEB_SEARCH_FAILED", "Brave search failed: " + e.getMessage(), HttpStatus.BAD_GATEWAY, e);
        }

        List<WebSearchResultDTO> results = new ArrayList<>();
        for (JsonNode result : objectMapper.readTree(response).path("web").path("results")) {
            results.add(WebSearchResultDTO.builder()
                    .title(result.path("title").asText(null))
                    .url(result.path("url").asText(null))
                    .snippet(result.path("description").asText(null))
                    .date(result.path("page_age").asText(result.path("age").asText(null)))
                    .build());
        }
        return results;
    }
}
