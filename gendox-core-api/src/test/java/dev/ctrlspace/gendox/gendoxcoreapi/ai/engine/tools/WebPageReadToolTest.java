package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools;

import com.knuddels.jtokkit.Encodings;
import com.knuddels.jtokkit.api.Encoding;
import com.knuddels.jtokkit.api.ModelType;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.ToolExecutionContext;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.integrations.webScrape.WebPageContentDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.integrations.webSearch.WebSearchService;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.StringNode;

import java.util.UUID;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class WebPageReadToolTest {

    private static final String URL = "https://gendox.dev/docs";

    private final Encoding encoding = Encodings.newDefaultEncodingRegistry().getEncodingForModel(ModelType.GPT_4O);
    private final WebSearchService webSearchService = mock(WebSearchService.class);
    private final WebPageReadTool tool = new WebPageReadTool(webSearchService, JsonMapper.shared(), encoding, 100, 400);
    private final ToolExecutionContext context = new ToolExecutionContext(project(), null, null, null, null, null);

    private static Project project() {
        Project project = new Project();
        project.setId(UUID.randomUUID());
        project.setOrganizationId(UUID.randomUUID());
        return project;
    }

    private JsonNode read(String markdown, String arguments) throws Exception {
        when(webSearchService.readPage(any(), any(), eq(URL), anyBoolean()))
                .thenReturn(WebPageContentDTO.builder().url(URL).title("Docs").markdown(markdown).build());
        return tool.execute(StringNode.valueOf(arguments), context);
    }

    // 300 lines of about 10 tokens each, with a heading every 100 lines
    private static String page() {
        return IntStream.rangeClosed(1, 300)
                .mapToObj(n -> n % 100 == 1 ? "# Part " + (n / 100 + 1) : "Line " + n + " of the gendox page text here")
                .collect(Collectors.joining("\n"));
    }

    @Test
    void theFirstReadIsFreshAndGivesTheSizeTheHeadingsAndAFirstSectionWithinItsBudget() throws Exception {
        JsonNode result = read(page(), "{\"url\":\"" + URL + "\"}");

        verify(webSearchService).readPage(any(), any(), eq(URL), eq(true));
        assertTrue(result.path("file").asText().startsWith("./web/Docs | url=" + URL + " | tokens="));
        assertTrue(result.path("file").asText().contains("lines=300"));
        assertEquals("1 # Part 1\n101 # Part 2\n201 # Part 3", result.path("headings").asText());
        String text = result.path("text").asText();
        assertTrue(text.startsWith("1 | # Part 1\n2 | Line 2"));
        assertTrue(encoding.countTokens(text) <= 100 + 3 * text.lines().count());
        assertTrue(result.path("next").asText().contains("line_start="));
    }

    @Test
    void aLaterSectionUsesTheKeptCopyAndGetsTheLargerBudget() throws Exception {
        JsonNode result = read(page(), "{\"url\":\"" + URL + "\",\"line_start\":101,\"line_end\":130}");

        verify(webSearchService).readPage(any(), any(), eq(URL), eq(false));
        assertTrue(result.path("text").asText().startsWith("101 | # Part 2\n"));
        assertTrue(result.path("text").asText().endsWith("130 | Line 130 of the gendox page text here\n"));
        assertFalse(result.has("headings"));
        assertFalse(result.has("next"));
    }

    @Test
    void aLineLargerThanTheSectionIsCutAtTheBudget() throws Exception {
        JsonNode result = read("word ".repeat(1000), "{\"url\":\"" + URL + "\"}");

        String text = result.path("text").asText();
        assertTrue(text.startsWith("1 | word word"));
        assertTrue(text.endsWith(" …(line cut)\n"));
        assertTrue(encoding.countTokens(text) < 120);
    }
}
