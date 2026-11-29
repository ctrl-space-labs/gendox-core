package dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webScrape.firecrawl.request;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder(toBuilder = true)
@AllArgsConstructor
@NoArgsConstructor
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public class FirecrawlScrapeRequest {
    private String url;
    private List<String> formats;
    private Boolean onlyMainContent;
    // how old a copy from Firecrawl's cache may be, in ms; null keeps Firecrawl's default (2 days), 0 always fetches
    private Long maxAge;
}
