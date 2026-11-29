package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webSearch.WebSearchResultDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.constants.ConnectorTypesConstants;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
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
import java.util.Map;

/**
 * Perplexity Search API, in its fast mode: POST /search returns ranked results with a snippet of each page.
 */
@Service
public class PerplexityWebSearchProvider implements WebSearchProvider {

    public static final String NAME = "PERPLEXITY";

    private final RestClient restClient;
    private final ObjectMapper objectMapper;
    private final String baseUrl;
    private final String platformApiKey;

    public PerplexityWebSearchProvider(RestTemplate restTemplate,
                                       ObjectMapper objectMapper,
                                       @Value("${gendox.integrations.web-search.perplexity.base-url}") String baseUrl,
                                       @Value("${gendox.integrations.web-search.perplexity.api-key:}") String platformApiKey) {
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
        return ConnectorTypesConstants.WEB_SEARCH_PERPLEXITY;
    }

    @Override
    public String getPlatformApiKey() {
        return platformApiKey;
    }

    @Override
    public List<WebSearchResultDTO> search(String query, int maxResults, String apiKey) throws GendoxException {
        String response;
        try {
            response = restClient.post()
                    .uri(baseUrl + "/search")
                    .header(HttpHeaders.AUTHORIZATION, "Bearer " + apiKey)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(Map.of("query", query, "max_results", maxResults, "search_type", "fast"))
                    .retrieve()
                    .body(String.class);
        } catch (RestClientException e) {
            throw new GendoxException("WEB_SEARCH_FAILED", "Perplexity search failed: " + e.getMessage(), HttpStatus.BAD_GATEWAY, e);
        }

        List<WebSearchResultDTO> results = new ArrayList<>();
        for (JsonNode result : objectMapper.readTree(response).path("results")) {
            results.add(WebSearchResultDTO.builder()
                    .title(result.path("title").asText(null))
                    .url(result.path("url").asText(null))
                    .snippet(result.path("snippet").asText(null))
                    .date(result.path("date").asText(result.path("last_updated").asText(null)))
                    .build());
        }
        return results;
    }
}
