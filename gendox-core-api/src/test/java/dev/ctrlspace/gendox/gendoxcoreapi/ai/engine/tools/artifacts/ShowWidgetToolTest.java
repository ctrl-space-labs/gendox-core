package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.artifacts;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.ToolExecutionContext;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ArtifactService;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ShowWidgetToolTest {

    private final ObjectMapper objectMapper = JsonMapper.shared();
    private final ArtifactService artifactService = mock(ArtifactService.class);
    private final ShowWidgetTool tool = new ShowWidgetTool(artifactService, objectMapper);

    private ToolExecutionContext contextIn(UUID threadId) {
        Message message = new Message();
        message.setThreadId(threadId);
        return new ToolExecutionContext(null, null, message, List.of(), null, null);
    }

    private JsonNode widget() {
        return objectMapper.createObjectNode()
                .put("title", "Bath picks")
                .put("kind", "HTML")
                .put("content", "<div>cards</div>");
    }

    @Test
    void aWidgetIsShownInAPublicThread_whereArtifactsAreNot() throws GendoxException {
        // a website visitor's conversation: artifacts are refused there
        doThrow(new GendoxException("ARTIFACTS_NOT_IN_PUBLIC_THREADS", "no", HttpStatus.FORBIDDEN))
                .when(artifactService).requireArtifactsAllowedIn(any());

        JsonNode result = tool.execute(widget(), contextIn(UUID.randomUUID()));

        assertTrue(result.get("shown").asBoolean());
        assertEquals("Bath picks", result.get("title").asText());
        assertEquals("html", result.get("kind").asText());
        verify(artifactService).checkWidget("HTML", "<div>cards</div>");
    }

    @Test
    void aWidgetWhoseContentIsRefusedIsNotShown() throws GendoxException {
        doThrow(new GendoxException("WIDGET_KIND_NOT_SUPPORTED", "no", HttpStatus.BAD_REQUEST))
                .when(artifactService).checkWidget(any(), any());

        assertThrows(GendoxException.class, () -> tool.execute(widget(), contextIn(UUID.randomUUID())));
    }
}
