package dev.ctrlspace.gendox.gendoxcoreapi.services;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxRuntimeException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import dev.ctrlspace.gendox.gendoxcoreapi.model.MessageLocalContext;
import org.junit.jupiter.api.Test;
import java.util.List;
import static org.mockito.Mockito.when;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class AutomationServiceTest extends CompletionServiceFixture {
    @Test
    void zoneChangesAndMissedOccurrences() {
        var before = Instant.parse("2026-03-27T10:00:00Z");
        assertEquals(Instant.parse("2026-03-30T06:00:00Z"),
                AutomationService.next("0 0 9 * * MON-FRI", "Europe/Athens", before).toInstant());
        assertEquals(Instant.parse("2026-10-26T07:00:00Z"),
                AutomationService.next("0 0 9 * * MON-FRI", "Europe/Athens", Instant.parse("2026-10-23T09:00:00Z")).toInstant());
        assertNull(AutomationService.next(null, "UTC", before));
        assertThrows(GendoxRuntimeException.class, () -> AutomationService.next("* * * * * *", "UTC", before));
        assertThrows(GendoxRuntimeException.class, () -> AutomationService.next(null, "Nowhere", before));
    }

    @Test
    void serverRunKeepsServerToolsAndExcludesDeviceTools() throws Exception {
        var marker = new MessageLocalContext();
        marker.setContextTypeName(AutomationWorker.CONTEXT);
        question.getLocalContexts().add(marker);
        agent.setAdvancedSearchMode("AUTO");
        agent.getAiTools().add(AiTools.builder().type("function").execution("CLIENT")
                .jsonSchema("{\"name\":\"pick_file\"}").build());
        when(aiToolRegistry.supports("advanced_search")).thenReturn(true);
        respondWithAnswer();
        service.getCompletionSearch(question, project);
        assertEquals(List.of("advanced_search"), toolNames(sentTools.getFirst()));
    }

    @Test
    void configuredApprovalSurvivesChatToolAssembly() throws Exception {
        agent.setAdvancedSearchMode("AUTO");
        agent.getAiTools().add(AiTools.builder().type("function").requiresApproval(true)
                .jsonSchema("{\"name\":\"advanced_search\"}").build());
        respondWithAnswer();
        service.getCompletionSearch(question, project);
        assertTrue(sentTools.getFirst().getFirst().isRequiresApproval());
    }
}
