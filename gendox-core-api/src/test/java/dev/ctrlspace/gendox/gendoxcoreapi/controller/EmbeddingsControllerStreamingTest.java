package dev.ctrlspace.gendox.gendoxcoreapi.controller;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.streaming.CompletionDelta;
import dev.ctrlspace.gendox.gendoxcoreapi.converters.MessageLocalContextConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.CompletionTurn;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Message;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Project;
import dev.ctrlspace.gendox.gendoxcoreapi.model.ProjectAgent;
import dev.ctrlspace.gendox.gendoxcoreapi.model.Type;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.CompletionMessageDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.model.dtos.CompletionStatusDTO;
import dev.ctrlspace.gendox.gendoxcoreapi.services.*;
import dev.ctrlspace.gendox.gendoxcoreapi.utils.SecurityUtils;
import dev.ctrlspace.gendox.spring.batch.services.DeepThinkingBatchService;
import jakarta.servlet.ServletException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.batch.core.job.JobExecution;
import org.springframework.batch.core.job.JobInstance;
import org.springframework.batch.core.job.parameters.JobParameters;
import org.springframework.core.task.TaskExecutor;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import org.mockito.InOrder;

import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** JSON and SSE answers come from the same completion; the stream flag only picks the transport. */
class EmbeddingsControllerStreamingTest {

    final UUID projectId = UUID.randomUUID();
    final UUID threadId = UUID.randomUUID();
    final Project project = new Project();
    final Message saved = new Message();
    final ProjectService projects = mock(ProjectService.class);
    final SubscriptionValidationService subscriptions = mock(SubscriptionValidationService.class);
    final MessageLocalContextConverter contextConverter = mock(MessageLocalContextConverter.class);
    final MessageLocalContextService contexts = mock(MessageLocalContextService.class);
    final MessageService messages = mock(MessageService.class);
    final CompletionService completions = mock(CompletionService.class);
    final CompletionTurnService turns = mock(CompletionTurnService.class);
    final ChatThreadNamingService naming = mock(ChatThreadNamingService.class);
    final DeepThinkingBatchService deep = mock(DeepThinkingBatchService.class);
    final SecurityUtils security = mock(SecurityUtils.class);
    final AiModelService models = mock(AiModelService.class);
    final SubscriptionAiModelTierService modelTiers = mock(SubscriptionAiModelTierService.class);
    // Background work is collected and run by the test, after the response has started
    final List<Runnable> background = new ArrayList<>();
    final TaskExecutor executor = background::add;
    MockMvc mvc;

    @BeforeEach
    void setup() throws Exception {
        project.setId(projectId);
        project.setOrganizationId(UUID.randomUUID());
        ProjectAgent agent = new ProjectAgent();
        agent.setCompletionModel(new AiModel());
        project.setProjectAgent(agent);
        saved.setId(UUID.randomUUID());
        saved.setThreadId(threadId);

        when(projects.getProjectById(projectId)).thenReturn(project);
        doCallRealMethod().when(modelTiers).validateCompletionModel(any(), any());
        when(contextConverter.toEntities(any(), any())).thenReturn(List.of());
        when(contexts.buildContextsFromDocumentIds(any(), any(), anyString())).thenReturn(List.of());
        when(contexts.getImageContentPartsFromLocalContext(any())).thenReturn(List.of());
        when(messages.createMessage(any())).thenReturn(saved);
        when(completions.getCompletionSearch(eq(saved), eq(project), isNull(), any(CompletionListener.class)))
                .thenAnswer(invocation -> answer(invocation.getArgument(3)));

        EmbeddingsController controller = new EmbeddingsController(mock(EmbeddingService.class), mock(TrainingService.class), completions,
                messages, mock(OrganizationModelKeyService.class), subscriptions, projects, contextConverter, contexts, deep,
                turns, naming, mock(DocumentSectionService.class), security, executor, models, modelTiers);
        mvc = MockMvcBuilders.standaloneSetup(controller).build();
    }

    // Streams one token, as a provider would, then returns the answer
    private CompletionMessageDTO answer(CompletionListener listener) {
        if (listener.deltas() != null) {
            listener.deltas().accept(new CompletionDelta("value", "token"));
        }
        return CompletionMessageDTO.builder().threadId(threadId).messages(List.of()).provenAiMetadata(List.of()).build();
    }

    @Test
    void withoutStreamFlagAnswersJsonInTheRequest() throws Exception {
        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\"}"))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
                .andExpect(jsonPath("$.threadId").value(threadId.toString()))
                .andExpect(jsonPath("$.status").doesNotExist())
                .andExpect(jsonPath("$.resumeToken").doesNotExist());

        verify(subscriptions).validateChatMessage(eq(project), any(), any(), anyString());
        verify(completions).getCompletionSearch(eq(saved), eq(project), isNull(),
                argThat(listener -> !(listener instanceof SseCompletionListener) && !listener.waitsForClientTools()));
        // only the naming of the new thread runs in the background
        assertEquals(1, background.size());
    }

    @Test
    void aNewThreadIsNamedInTheBackground() throws Exception {
        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\"}"))
                .andExpect(status().isOk());

        verify(naming, never()).nameThread(any(), any());
        background.forEach(Runnable::run);
        verify(naming).nameThread(saved, project);
    }

    @Test
    void anExistingThreadIsNotNamedAgain() throws Exception {
        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"threadId\":\"" + threadId + "\",\"value\":\"question\"}"))
                .andExpect(status().isOk());

        background.forEach(Runnable::run);
        verify(naming, never()).nameThread(any(), any());
    }

    @Test
    void aNewMessageCancelsTheWaitingTurnBeforeItIsSaved() throws Exception {
        Message cancelled = new Message();
        cancelled.setRole("tool");
        cancelled.setToolCallId("pending-tool");
        cancelled.setValue("{\"error\":\"CLIENT_TOOL_CANCELLED\"}");
        when(turns.cancelWaitingTurn(threadId)).thenReturn(List.of(cancelled));

        MvcResult result = mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"threadId\":\"" + threadId + "\",\"value\":\"question\",\"stream\":true}"))
                .andExpect(request().asyncStarted())
                .andReturn();

        // The cancelled calls' results must come before the new question in the history
        InOrder order = inOrder(turns, messages);
        order.verify(turns).cancelWaitingTurn(threadId);
        order.verify(messages).createMessage(any());
        background.forEach(Runnable::run);
        mvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("event:message")))
                .andExpect(content().string(containsString("CLIENT_TOOL_CANCELLED")));
    }

    @Test
    void withStreamFlagRunsTheSameCompletionInTheBackgroundAndStreamsIt() throws Exception {
        MvcResult result = mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\",\"stream\":true,\"clientToolResults\":true}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        background.forEach(Runnable::run);

        mvc.perform(asyncDispatch(result))
                .andExpect(status().isOk())
                .andExpect(content().contentTypeCompatibleWith(MediaType.TEXT_EVENT_STREAM))
                .andExpect(header().string("X-Accel-Buffering", "no"))
                .andExpect(content().string(containsString("event:start")))
                .andExpect(content().string(containsString("event:delta")))
                .andExpect(content().string(containsString("event:done")));
        verify(subscriptions).validateChatMessage(eq(project), any(), any(), anyString());
        verify(completions).getCompletionSearch(eq(saved), eq(project), isNull(),
                argThat(listener -> listener instanceof SseCompletionListener && listener.waitsForClientTools()));
    }

    @Test
    void anAnonymousSessionGetsItsResumeTokenWithTheStartEvent() throws Exception {
        when(turns.startToken(saved)).thenReturn("start-token");
        MvcResult result = mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\",\"stream\":true,\"clientToolResults\":true}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        background.forEach(Runnable::run);

        mvc.perform(asyncDispatch(result))
                .andExpect(content().string(containsString("\"resumeToken\":\"start-token\"")));
        verify(subscriptions).validateChatMessage(eq(project), any(), any(), anyString());
        verify(completions).getCompletionSearch(eq(saved), eq(project), isNull(),
                argThat(listener -> "start-token".equals(listener.getResumeToken())));
    }

    @Test
    void aClientThatRunsNoToolsGetsNoResumeToken() throws Exception {
        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\"}"))
                .andExpect(status().isOk());
        verify(turns, never()).startToken(any());
    }

    @Test
    void aToolResultThatIsNotTheLastReturnsTheWaitingStatus() throws Exception {
        when(turns.saveResult(threadId, "call", "{\"status\":\"shipped\"}", projectId, "session")).thenReturn(Optional.empty());
        when(turns.getStatus(threadId, "session")).thenReturn(CompletionStatusDTO.of(threadId, CompletionTurn.WAITING_FOR_TOOLS));

        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .header("X-Gendox-Completion-Token", "session")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"threadId\":\"" + threadId + "\",\"role\":\"tool\",\"toolCallId\":\"call\",\"value\":\"{\\\"status\\\":\\\"shipped\\\"}\"}"))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.status").value("WAITING_FOR_TOOLS"));

        verify(messages, never()).createMessage(any());
        verify(completions, never()).getCompletionSearch(any(), any(), any(), any());
        verify(completions, never()).resumeCompletionSearch(any(), any(), any());
        verifyNoInteractions(subscriptions);
    }

    @Test
    void theLastToolResultResumesTheTurn() throws Exception {
        CompletionTurn turn = new CompletionTurn();
        turn.setUserMessageId(saved.getId());
        when(turns.saveResult(eq(threadId), eq("call"), eq("done"), eq(projectId), any())).thenReturn(Optional.of(turn));
        when(messages.getMessageById(saved.getId())).thenReturn(saved);
        when(completions.resumeCompletionSearch(eq(turn), isNull(), any())).thenReturn(CompletionMessageDTO.builder().threadId(threadId).build());

        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"threadId\":\"" + threadId + "\",\"role\":\"tool\",\"toolCallId\":\"call\",\"value\":\"done\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.threadId").value(threadId.toString()));

        verify(completions).resumeCompletionSearch(eq(turn), isNull(), argThat(CompletionListener::waitsForClientTools));
        verify(messages, never()).createMessage(any());
        // the turn passed the message limits when it started
        verifyNoInteractions(subscriptions);
    }

    @Test
    void aContinuationWithAModelThePlanDoesNotAllowIsRejectedBeforeTheResultIsSaved() throws Exception {
        chosenCompletionModel();

        ServletException error = assertThrows(ServletException.class, () -> mvc.perform(
                post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"threadId":"%s","role":"tool","toolCallId":"call","value":"done","completionModelName":"GPT-5-MINI"}
                                """.formatted(threadId))));
        assertEquals("NO_ACCESS_TO_COMPLETION_MODEL", ((GendoxException) error.getCause()).getErrorCode());
        verifyNoInteractions(turns, completions, subscriptions);
    }

    @Test
    void aStreamedTurnThatFailsIsSavedAsFailed() throws Exception {
        when(completions.getCompletionSearch(eq(saved), eq(project), isNull(), any(CompletionListener.class)))
                .thenThrow(new RuntimeException("model unavailable"));

        MvcResult result = mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\",\"stream\":true}"))
                .andExpect(request().asyncStarted())
                .andReturn();
        background.forEach(Runnable::run);

        mvc.perform(asyncDispatch(result))
                .andExpect(content().string(containsString("event:error")));
        verify(turns).fail(saved);
    }

    @Test
    void aTurnAnsweredAsJsonThatFailsIsSavedAsFailed() throws Exception {
        when(completions.getCompletionSearch(eq(saved), eq(project), isNull(), any(CompletionListener.class)))
                .thenThrow(new RuntimeException("model unavailable"));

        assertThrows(Exception.class, () -> mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\"}")));
        verify(turns).fail(saved);
    }

    @Test
    void deepThinkingKeepsItsAcceptedJobResponse() throws Exception {
        when(deep.runDeepThinking(any(), any(), any())).thenReturn(new JobExecution(77L, new JobInstance(1L, "deepThinkingJob"), new JobParameters()));
        when(security.hasAuthority("OP_READ_DOCUMENT", "getRequestedProjectsFromRequestParams")).thenReturn(true);

        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"value":"question","deepThinking":true,"stream":true,"completionModelName":"GPT-5-MINI"}
                                """))
                .andExpect(status().isAccepted())
                .andExpect(jsonPath("$.jobExecutionId").value(77));

        verify(completions, never()).getCompletionSearch(any(), any(), any(), any());
        verifyNoInteractions(models);
        verify(subscriptions).validateChatMessage(eq(project), eq(project.getProjectAgent().getCompletionModel()), any(), anyString());
        assertEquals(1, background.size());
    }

    @Test
    void aMemberChatsWithTheModelChosenInTheChat() throws Exception {
        AiModel chosen = chosenCompletionModel();
        when(modelTiers.hasAccessToModel(project.getOrganizationId(), chosen)).thenReturn(true);

        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\",\"completionModelName\":\"GPT-5-MINI\"}"));

        verify(completions).getCompletionSearch(eq(saved), eq(project),
                argThat(overrides -> "GPT-5-MINI".equals(overrides.getCompletionModelName())), any(CompletionListener.class));
        // the message limit is the chosen model's: a model on Gendox's key gets a smaller share
        verify(subscriptions).validateChatMessage(eq(project), eq(chosen), any(), anyString());
    }

    @Test
    void chatOverridesNeedAnActiveCompletionModelAllowedByThePlan() throws Exception {
        AiModel chosen = chosenCompletionModel();
        var request = post("/messages/completions").param("projectId", projectId.toString())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"value\":\"question\",\"completionModelName\":\"GPT-5-MINI\"}");

        chosen.setIsActive(false);
        ServletException inactive = assertThrows(ServletException.class, () -> mvc.perform(request));
        assertEquals("INACTIVE_COMPLETION_MODEL", ((GendoxException) inactive.getCause()).getErrorCode());

        chosen.setIsActive(true);
        chosen.getAiModelType().setName("SEMANTIC_SEARCH_MODEL");
        ServletException wrongType = assertThrows(ServletException.class, () -> mvc.perform(request));
        assertEquals("INVALID_COMPLETION_MODEL", ((GendoxException) wrongType.getCause()).getErrorCode());

        chosen.getAiModelType().setName("COMPLETION_MODEL");
        ServletException wrongTier = assertThrows(ServletException.class, () -> mvc.perform(request));
        assertEquals("NO_ACCESS_TO_COMPLETION_MODEL", ((GendoxException) wrongTier.getCause()).getErrorCode());
        verifyNoInteractions(subscriptions, messages, completions);
    }

    private AiModel chosenCompletionModel() throws Exception {
        when(security.hasAuthority("OP_READ_DOCUMENT", "getRequestedProjectsFromRequestParams")).thenReturn(true);
        AiModel chosen = new AiModel();
        chosen.setIsActive(true);
        Type type = new Type();
        type.setName("COMPLETION_MODEL");
        chosen.setAiModelType(type);
        when(models.getByName("GPT-5-MINI", project.getOrganizationId())).thenReturn(chosen);
        return chosen;
    }

    @Test
    void aVisitorOfAPublicAgentChatsWithTheAgentsModel() throws Exception {
        mvc.perform(post("/messages/completions").param("projectId", projectId.toString())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"value\":\"question\",\"completionModelName\":\"GPT-5-MINI\"}"))
                .andExpect(status().isOk());

        verify(completions).getCompletionSearch(eq(saved), eq(project), isNull(), any(CompletionListener.class));
    }
}
