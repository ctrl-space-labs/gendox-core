package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webSearch;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * One web search result, the same for every search provider.
 */
@Data
@AllArgsConstructor
@NoArgsConstructor
@Builder(toBuilder = true)
public class WebSearchResultDTO {
    private String title;
    private String url;
    private String snippet;
    // when the page was published or last updated, as the provider gives it; null when unknown
    private String date;
}
