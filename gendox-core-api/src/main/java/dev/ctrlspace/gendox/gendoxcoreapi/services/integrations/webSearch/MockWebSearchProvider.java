package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch;

import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webSearch.WebSearchResultDTO;
import org.springframework.stereotype.Service;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.stream.IntStream;

/**
 * Results made up from the query, with no key and no cost: for tests, as mock-gemini-2.0-flash is for completions.
 */
@Service
public class MockWebSearchProvider implements WebSearchProvider {

    public static final String NAME = "MOCK";

    @Override
    public String getName() {
        return NAME;
    }

    @Override
    public String getConnectorType() {
        return null;
    }

    @Override
    public String getPlatformApiKey() {
        return "mock";
    }

    @Override
    public List<WebSearchResultDTO> search(String query, int maxResults, String apiKey) {
        String q = URLEncoder.encode(query, StandardCharsets.UTF_8);
        return IntStream.rangeClosed(1, Math.min(maxResults, 3))
                .mapToObj(i -> WebSearchResultDTO.builder()
                        .title("Mock result " + i + " for " + query)
                        .url("https://example.com/mock-search/" + i + "?q=" + q)
                        .snippet("This is mock web search result " + i + " for: " + query)
                        .date("2026-01-0" + i)
                        .build())
                .toList();
    }
}
