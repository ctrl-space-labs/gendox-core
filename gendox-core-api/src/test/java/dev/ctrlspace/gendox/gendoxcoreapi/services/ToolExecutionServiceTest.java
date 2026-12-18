package dev.ctrlspace.gendox.gendoxcoreapi.services;

import tools.jackson.databind.json.JsonMapper;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.AiModelMessage;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolHandler;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.AiToolRegistry;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine.ToolExecutionContext;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.ToolsHandlerAdvice;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import dev.ctrlspace.gendox.gendoxcoreapi.model.CompletionTurn.PendingCall;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.services.ToolExecutionService.ToolRound;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.CancellationToken;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** Where a tool call runs: in Gendox, on the client while the turn waits, on the client as an action, or not at all. */
class ToolExecutionServiceTest {

    final ObjectMapper mapper = JsonMapper.shared();
    final AiToolRegistry aiToolRegistry = mock(AiToolRegistry.class);
    final ToolExecutionService service = new ToolExecutionService(aiToolRegistry, mapper, new ToolsHandlerAdvice());

    final Project project = new Project();
    final ProjectAgent agent = new ProjectAgent();
    final CancellationToken token = new CancellationToken(() -> false);
    final List<AiModelMessage> history = new ArrayList<>();
    final List<JsonNode> toldToTheClient = new ArrayList<>();
    final CompletionListener listener = new CompletionListener(true) {
        @Override
        public void onClientToolCalls(Message assistant, List<JsonNode> toolCalls) {
            toldToTheClient.addAll(toolCalls);
        }
    };

    private static AiTools tool(String name, String execution) {
        return AiTools.builder().type("function").execution(execution).jsonSchema("{\"name\":\"" + name + "\"}").build();
    }

    private CompletionRuntimeContext offering(AiTools... tools) {
        return new CompletionRuntimeContext(project, agent, "Question", "Be helpful", null, null, null, List.of(tools),
                UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), token);
    }

    private Message assistantCalling(String... names) {
        Message assistant = new Message();
        assistant.setId(UUID.randomUUID());
        assistant.setRole("assistant");
        var calls = mapper.createArrayNode();
        for (String name : names) {
            ObjectNode call = calls.addObject().put("id", "call-" + name).put("type", "function");
            call.putObject("function").put("name", name).put("arguments", "{\"q\":\"" + name + "\"}");
        }
        assistant.setToolCalls(calls);
        return assistant;
    }

    @Test
    void aToolWithAHandlerRunsInGendox() throws Exception {
        AiTools lookup = tool("lookup", "ACTION");
        Message assistant = assistantCalling("lookup");
        when(aiToolRegistry.supports("lookup")).thenReturn(true);
        when(aiToolRegistry.execute(eq("lookup"), any(), any())).thenReturn(mapper.readTree("{\"found\":3}"));

        ToolRound round = service.run(assistant, history, offering(lookup), listener, true);

        assertTrue(round.pending().isEmpty());
        AiModelMessage result = round.results().getFirst();
        assertEquals("tool", result.getRole());
        assertEquals("call-lookup", result.getToolCallId());
        assertEquals("lookup", result.getName());
        assertEquals("{\"found\":3}", result.getContent());
        assertTrue(toldToTheClient.isEmpty());

        ArgumentCaptor<JsonNode> arguments = ArgumentCaptor.forClass(JsonNode.class);
        ArgumentCaptor<ToolExecutionContext> context = ArgumentCaptor.forClass(ToolExecutionContext.class);
        verify(aiToolRegistry).execute(eq("lookup"), arguments.capture(), context.capture());
        assertEquals("{\"q\":\"lookup\"}", arguments.getValue().asText());
        assertEquals(new ToolExecutionContext(project, agent, assistant, history, lookup, token), context.getValue());
    }

    @Test
    void aClientToolTheClientAnswersIsLeftPending() {
        Message assistant = assistantCalling("pick_file");

        ToolRound round = service.run(assistant, history, offering(tool("pick_file", "CLIENT")), listener, true);

        assertTrue(round.results().isEmpty());
        assertEquals(List.of(new PendingCall("call-pick_file", assistant.getId(), "pick_file", "{\"q\":\"pick_file\"}", "CLIENT", false)), round.pending());
        assertTrue(toldToTheClient.isEmpty());
        verify(aiToolRegistry, never()).execute(any(), any(), any());
    }

    @Test
    void aClientToolNobodyWaitsForIsToldItRan() {
        Message assistant = assistantCalling("pick_file");

        ToolRound round = service.run(assistant, history, offering(tool("pick_file", "CLIENT")), listener, false);

        assertTrue(round.pending().isEmpty());
        assertEquals("{\"status\":\"executed\"}", round.results().getFirst().getContent());
        assertEquals(1, toldToTheClient.size());
        verify(aiToolRegistry, never()).execute(any(), any(), any());
    }

    @Test
    void anActionOfThePageIsToldItRanAndThePageHearsOfIt() throws Exception {
        Message assistant = assistantCalling("lookup", "open_page", "pick_file");
        when(aiToolRegistry.supports("lookup")).thenReturn(true);
        when(aiToolRegistry.execute(eq("lookup"), any(), any())).thenReturn(mapper.readTree("{\"found\":3}"));

        ToolRound round = service.run(assistant, history,
                offering(tool("lookup", "ACTION"), tool("open_page", "ACTION"), tool("pick_file", "CLIENT")), listener, true);

        // results in the order of the calls; the CLIENT call waits
        assertEquals(List.of("call-lookup", "call-open_page"), round.results().stream().map(AiModelMessage::getToolCallId).toList());
        assertEquals(List.of("{\"found\":3}", "{\"status\":\"executed\"}"), round.results().stream().map(AiModelMessage::getContent).toList());
        assertEquals(List.of("pick_file"), round.pending().stream().map(PendingCall::name).toList());
        assertEquals(List.of("call-open_page"), toldToTheClient.stream().map(call -> call.get("id").asText()).toList());
    }

    @Test
    void anActionThatAsksFirstWaitsForTheUserInsteadOfBeingToldItRan() {
        Message assistant = assistantCalling("open_page");
        AiTools openPage = tool("open_page", "ACTION");
        openPage.setRequiresApproval(true);

        ToolRound round = service.run(assistant, history, offering(openPage), listener, true);

        assertTrue(round.results().isEmpty());
        assertEquals(List.of(new PendingCall("call-open_page", assistant.getId(), "open_page", "{\"q\":\"open_page\"}", "ACTION", true)), round.pending());
        assertTrue(toldToTheClient.isEmpty());
    }

    @Test
    void aToolThatAsksFirstDoesNotRunWhenTheTurnCannotWait() {
        Message assistant = assistantCalling("open_page", "pick_file");
        AiTools openPage = tool("open_page", "ACTION");
        openPage.setRequiresApproval(true);
        AiTools pickFile = tool("pick_file", "CLIENT");
        pickFile.setRequiresApproval(true);

        ToolRound round = service.run(assistant, history, offering(openPage, pickFile), listener, false);

        assertTrue(round.pending().isEmpty());
        assertTrue(toldToTheClient.isEmpty());
        assertEquals(2, round.results().size());
        round.results().forEach(result -> assertTrue(result.getContent().contains("\"declined\":true")));
    }

    @Test
    void aToolThatIsNotOfferedDoesNotRunEvenWhenGendoxHasAHandlerForIt() throws Exception {
        Message assistant = assistantCalling("run_task", "lookup");
        when(aiToolRegistry.supports(anyString())).thenReturn(true);
        when(aiToolRegistry.execute(eq("lookup"), any(), any())).thenReturn(mapper.readTree("{\"found\":3}"));

        ToolRound round = service.run(assistant, history, offering(tool("lookup", "ACTION"), tool("count", "ACTION")), listener, true);

        // an error result for the call that is not offered, and the other call still runs
        assertEquals(List.of("call-run_task", "call-lookup"), round.results().stream().map(AiModelMessage::getToolCallId).toList());
        AiModelMessage refused = round.results().getFirst();
        assertEquals("tool", refused.getRole());
        assertEquals("run_task", refused.getName());
        JsonNode error = mapper.readTree(refused.getContent());
        assertEquals("AI_TOOL_NOT_FOUND", error.get("errorCode").asText());
        assertEquals("Tool run_task is not available. Available tools: count, lookup", error.get("errorMessage").asText());
        assertEquals("run_task", error.get("metadata").get("tool").asText());
        assertTrue(round.pending().isEmpty());
        assertTrue(toldToTheClient.isEmpty());
        verify(aiToolRegistry, never()).execute(eq("run_task"), any(), any());
    }

    @Test
    void aCallWhenNoToolIsOfferedIsRefusedToo() throws Exception {
        ToolRound round = service.run(assistantCalling("lookup"), history, offering(), listener, true);

        JsonNode error = mapper.readTree(round.results().getFirst().getContent());
        assertEquals("Tool lookup is not available. No tools are available.", error.get("errorMessage").asText());
    }

    @Test
    void aGendoxToolThatAsksFirstWaitsForTheUserAndDoesNotRun() {
        Message assistant = assistantCalling("lookup");
        AiTools lookup = tool("lookup", "ACTION");
        lookup.setRequiresApproval(true);
        when(aiToolRegistry.supports("lookup")).thenReturn(true);

        ToolRound round = service.run(assistant, history, offering(lookup), listener, true);

        assertTrue(round.results().isEmpty());
        assertEquals(List.of(new PendingCall("call-lookup", assistant.getId(), "lookup", "{\"q\":\"lookup\"}", "SERVER", true)), round.pending());
        assertTrue(toldToTheClient.isEmpty());
        verify(aiToolRegistry, never()).execute(any(), any(), any());
    }

    @Test
    void aGendoxToolThatAsksFirstDoesNotRunWhenTheTurnCannotWait() {
        Message assistant = assistantCalling("lookup");
        AiTools lookup = tool("lookup", "ACTION");
        lookup.setRequiresApproval(true);
        when(aiToolRegistry.supports("lookup")).thenReturn(true);

        ToolRound round = service.run(assistant, history, offering(lookup), listener, false);

        assertTrue(round.pending().isEmpty());
        assertTrue(round.results().getFirst().getContent().contains("\"declined\":true"));
        verify(aiToolRegistry, never()).execute(any(), any(), any());
    }

    @Test
    void aClientThatOnlyAnswersApprovalsWaitsForAGendoxToolButNotForAClientTool() {
        Message assistant = assistantCalling("lookup", "pick_file");
        AiTools lookup = tool("lookup", "ACTION");
        lookup.setRequiresApproval(true);
        when(aiToolRegistry.supports("lookup")).thenReturn(true);

        ToolRound round = service.run(assistant, history, offering(lookup, tool("pick_file", "CLIENT")), listener, false, true);

        assertEquals(List.of("lookup"), round.pending().stream().map(PendingCall::name).toList());
        assertEquals("{\"status\":\"executed\"}", round.results().getFirst().getContent());
    }

    @Test
    void aBoundToolRunsOnlyAfterApprovalAndOnlyWhileOffered() throws Exception {
        var registry = new AiToolRegistry(List.of(), mapper, new ToolsHandlerAdvice());
        var execution = new ToolExecutionService(registry, mapper, new ToolsHandlerAdvice());
        var handler = mock(AiToolHandler.class);
        when(handler.getName()).thenReturn("mcp_write");
        when(handler.getParametersSchema()).thenReturn(mapper.createObjectNode().put("type", "object"));
        when(handler.execute(any(), any())).thenReturn(mapper.createObjectNode().put("done", true));
        var tool = registry.bind(handler, true);
        var assistant = assistantCalling("mcp_write");
        var waiting = execution.run(assistant, history, offering(tool), listener, false, true);
        var approved = List.of(waiting.pending().getFirst().withApproved());
        assertEquals("SERVER", approved.getFirst().execution());
        assertTrue(registry.getDefinition("mcp_write").isEmpty());
        var revoked = execution.runApproved(assistant, approved, history, offering(), () -> false);
        assertTrue(revoked.results().getFirst().getContent().contains("AI_TOOL_NOT_FOUND"));
        verify(handler, never()).execute(any(), any());
        var result = execution.runApproved(assistant, approved, history, offering(tool), () -> false);
        assertEquals("{\"done\":true}", result.results().getFirst().getContent());
        verify(handler).execute(any(), any());
    }

    @Test
    void anAllowedGendoxCallRunsWithItsArguments() throws Exception {
        Message assistant = assistantCalling("lookup");
        AiTools lookup = tool("lookup", "ACTION");
        lookup.setRequiresApproval(true);
        when(aiToolRegistry.supports("lookup")).thenReturn(true);
        when(aiToolRegistry.execute(eq("lookup"), any(), any())).thenReturn(mapper.readTree("{\"found\":3}"));
        PendingCall allowed = new PendingCall("call-lookup", assistant.getId(), "lookup", "{\"q\":\"x\"}", "SERVER", true).withApproved();

        ToolRound round = service.runApproved(assistant, List.of(allowed), history, offering(lookup), () -> false);

        assertEquals("call-lookup", round.results().getFirst().getToolCallId());
        assertEquals("{\"found\":3}", round.results().getFirst().getContent());
        ArgumentCaptor<JsonNode> arguments = ArgumentCaptor.forClass(JsonNode.class);
        verify(aiToolRegistry).execute(eq("lookup"), arguments.capture(), any());
        assertEquals("{\"q\":\"x\"}", arguments.getValue().asText());
    }

    @Test
    void anAllowedCallOfAToolNoLongerOfferedDoesNotRun() {
        Message assistant = assistantCalling("lookup");
        PendingCall allowed = new PendingCall("call-lookup", assistant.getId(), "lookup", "{}", "SERVER", true).withApproved();

        ToolRound round = service.runApproved(assistant, List.of(allowed), history, offering(), () -> false);

        assertTrue(round.results().getFirst().getContent().contains("AI_TOOL_NOT_FOUND"));
        verify(aiToolRegistry, never()).execute(any(), any(), any());
    }

    @Test
    void approvedCallsOfASupersededTurnAreAnsweredAsCancelledWithoutRunning() throws Exception {
        Message assistant = assistantCalling("lookup", "count");
        List<PendingCall> approved = List.of(
                new PendingCall("a", assistant.getId(), "lookup", "{}", "SERVER", true).withApproved(),
                new PendingCall("b", assistant.getId(), "count", "{}", "SERVER", true).withApproved());

        ToolRound round = service.runApproved(assistant, approved, history,
                offering(tool("lookup", "ACTION"), tool("count", "ACTION")), () -> true);

        assertEquals(List.of("a", "b"), round.results().stream().map(AiModelMessage::getToolCallId).toList());
        for (AiModelMessage result : round.results()) {
            assertEquals("TOOL_CALL_CANCELLED", mapper.readTree(result.getContent()).get("error").asText());
        }
        assertTrue(round.pending().isEmpty());
        verify(aiToolRegistry, never()).execute(any(), any(), any());
    }

    @Test
    void aNewQuestionDuringAnApprovedCallCancelsTheRemainingCalls() throws Exception {
        Message assistant = assistantCalling("lookup", "count");
        AtomicBoolean superseded = new AtomicBoolean(false);
        when(aiToolRegistry.supports(anyString())).thenReturn(true);
        when(aiToolRegistry.execute(eq("lookup"), any(), any())).thenAnswer(invocation -> {
            superseded.set(true);
            return mapper.readTree("{\"found\":3}");
        });
        List<PendingCall> approved = List.of(
                new PendingCall("a", assistant.getId(), "lookup", "{}", "SERVER", true).withApproved(),
                new PendingCall("b", assistant.getId(), "count", "{}", "SERVER", true).withApproved());

        ToolRound round = service.runApproved(assistant, approved, history,
                offering(tool("lookup", "ACTION"), tool("count", "ACTION")), superseded::get);

        assertEquals("{\"found\":3}", round.results().getFirst().getContent());
        assertEquals("b", round.results().getLast().getToolCallId());
        assertEquals("TOOL_CALL_CANCELLED", mapper.readTree(round.results().getLast().getContent()).get("error").asText());
        verify(aiToolRegistry).execute(eq("lookup"), any(), any());
        verify(aiToolRegistry, never()).execute(eq("count"), any(), any());
    }
}
