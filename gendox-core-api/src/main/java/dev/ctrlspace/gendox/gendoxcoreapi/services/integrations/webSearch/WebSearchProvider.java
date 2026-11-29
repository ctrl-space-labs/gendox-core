package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webSearch.WebSearchResultDTO;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * A search engine behind the web_search tool. A new engine is one more implementation.
 */
public interface WebSearchProvider {

    /** The value of project_agents.web_search_provider that selects this engine. */
    String getName();

    /** The organization connector that holds the organization's own API key, or null when the engine needs none. */
    @Nullable
    String getConnectorType();

    /** Gendox's own API key, used when the organization has no connector. Blank when not set. */
    String getPlatformApiKey();

    List<WebSearchResultDTO> search(String query, int maxResults, String apiKey) throws GendoxException;
}
