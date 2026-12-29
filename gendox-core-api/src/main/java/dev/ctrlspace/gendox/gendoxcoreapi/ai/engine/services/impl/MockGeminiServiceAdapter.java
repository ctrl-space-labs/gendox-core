package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.impl;

import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.streaming.CompletionDelta;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.node.JsonNodeFactory;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.*;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.openai.response.Choice;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.openai.response.EmbeddingData;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.openai.response.Usage;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.AiModelApiAdapterService;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.Set;

@Service
public class MockGeminiServiceAdapter implements AiModelApiAdapterService {

    Logger logger = LoggerFactory.getLogger(MockGeminiServiceAdapter.class);

    @Value("${GENDOX_MOCK_CLI_COMMAND_ENABLED:false}")
    private boolean mockCliCommandEnabled;

    private static final java.util.regex.Pattern CLI_SMOKE_PROMPT =
            java.util.regex.Pattern.compile("\\[gendox-cli-smoke] (allow|deny|stop|outside)\\b");

    protected Set<String> supportedApiType = Set.of("MOCK_GEMINI_API");

    @Override
    public EmbeddingResponse askEmbedding(EmbeddingMessage embeddingMessage, AiModel aiModel, String apiKey) {
        logger.info("MOCK GEMINI: Instant embedding for testing - model: {}", aiModel.getModel());

        // Return a mock embedding vector (1536 dimensions like text-embedding-ada-002)
        List<Double> mockEmbedding = generateMockEmbedding(1536);

        return EmbeddingResponse.builder()
                .model(aiModel.getModel())
                .object("list")
                .usage(Usage.builder()
                        .promptTokens(0)  // Free
                        .totalTokens(0)   // Free
                        .build())
                .data(List.of(
                        EmbeddingData.builder()
                                .embedding(mockEmbedding)
                                .index(0)
                                .object("embedding")
                                .build()))
                .build();
    }

    /** Streams the canned answer in small pieces, so streaming can be tried without a provider. */
    @Override
    public CompletionResponse askCompletion(List<AiModelMessage> messages, String agentRole, AiModel aiModel,
                                            AiModelRequestParams aiModelRequestParams, String apiKey,
                                            List<AiTools> tools, String toolChoice,
                                            @Nullable ObjectNode responseJsonSchema,
                                            @Nullable Consumer<CompletionDelta> deltas) {
        CompletionResponse response = askCompletion(messages, agentRole, aiModel, aiModelRequestParams, apiKey, tools, toolChoice, responseJsonSchema);
        if (deltas == null) {
            return response;
        }
        AiModelMessage message = response.getChoices().getFirst().getMessage();
        streamInPieces("reasoningContent", message.getReasoningContent(), deltas);
        streamInPieces("value", message.getContent(), deltas);
        return response;
    }

    /** Fixed commands for the native CLI smoke test, enabled only in its ephemeral stack. */
    private CompletionResponse mockLocalCommand(List<AiModelMessage> messages, List<AiTools> tools, AiModel aiModel) {
        if (!mockCliCommandEnabled || messages.isEmpty()
                || tools.stream().noneMatch(tool -> tool.getJsonSchema() != null
                            && tool.getJsonSchema().contains("\"run_command\""))) {
            return null;
        }
        AiModelMessage last = messages.getLast();
        if (!"user".equals(last.getRole()) || last.getContent() == null) {
            return null;
        }
        var scenario = CLI_SMOKE_PROMPT.matcher(last.getContent());
        if (!scenario.find()) {
            return null;
        }
        String script = switch (scenario.group(1)) {
            case "allow", "deny" ->
                    "echo gendox-cli-ok > gendox-cli-marker.txt; echo gendox-cli-ok";
            case "stop" -> "echo before-stop; sleep 20; echo after-stop";
            case "outside" -> "echo outside > ../gendox-cli-outside.txt";
            default -> null;
        };
        if (script == null) {
            return null;
        }
        ObjectNode arguments = JsonNodeFactory.instance.objectNode()
                .put("command", script)
                .put("description", "Verify the local command runner");
        ObjectNode call = JsonNodeFactory.instance.objectNode()
                .put("id", "mock-cli-" + UUID.randomUUID())
                .put("type", "function");
        call.putObject("function").put("name", "run_command").put("arguments", arguments.toString());
        return CompletionResponse.builder().model(aiModel.getModel())
                .usage(Usage.builder().completionTokens(1).promptTokens(1).totalTokens(2).build())
                .choices(List.of(Choice.builder().index(0).finishReason("tool_calls")
                        .message(AiModelMessage.builder().role("assistant")
                                .toolCalls(JsonNodeFactory.instance.arrayNode().add(call)).build()).build()))
                .build();
    }

    private static void streamInPieces(String field, String text, Consumer<CompletionDelta> deltas) {
        if (text == null) {
            return;
        }
        int pieceLength = 32;
        for (int start = 0; start < text.length(); start += pieceLength) {
            int end = Math.min(start + pieceLength, text.length());
            deltas.accept(new CompletionDelta(field, text.substring(start, end)));
        }
    }

    @Override
    public CompletionResponse askCompletion(List<AiModelMessage> messages, String agentRole, AiModel aiModel,
                                            AiModelRequestParams aiModelRequestParams, String apiKey,
                                            List<AiTools> tools, String toolChoice,
                                            @Nullable ObjectNode responseJsonSchema) {
        logger.info("MOCK GEMINI: Instant completion for testing - model: {}", aiModel.getModel());
        logger.debug("Messages count: {}, Agent role: {}, Tools: {}",
                messages.size(), agentRole, tools.size());

        CompletionResponse localCommand = mockLocalCommand(messages, tools, aiModel);
        if (localCommand != null) {
            return localCommand;
        }

        // Honor the chat contract in ALWAYS mode. CompletionService executes the real tool;
        // only the provider decision is deterministic. The next call returns the final answer.
        if ("required".equals(toolChoice) && offers(tools, "advanced_search")) {
            ObjectNode arguments = JsonNodeFactory.instance.objectNode();
            String question = messages.stream().filter(m -> "user".equals(m.getRole()))
                    .map(AiModelMessage::getContent).filter(java.util.Objects::nonNull)
                    .reduce((first, second) -> second).orElse("test document");
            arguments.put("search_query", question.substring(0, Math.min(4000, question.length())));
            return toolCall(aiModel, "advanced_search", arguments, "Searching project documents.");
        }

        // "search the web" in the question calls web_search once, when it is offered
        int question = java.util.stream.IntStream.range(0, messages.size())
                .filter(i -> "user".equals(messages.get(i).getRole())).max().orElse(-1);
        boolean asksTheWeb = question >= 0
                && String.valueOf(messages.get(question).getContent()).toLowerCase().contains("search the web");
        boolean searched = messages.subList(question + 1, messages.size()).stream()
                .anyMatch(m -> String.valueOf(m.getToolCalls()).contains("\"web_search\""));
        if (offers(tools, "web_search") && asksTheWeb && !searched) {
            return toolCall(aiModel, "web_search", JsonNodeFactory.instance.objectNode().put("query", "mock web search"),
                    "Searching the web.");
        }

        // "make an artifact" in the question calls create_artifact once, when it is offered
        boolean asksForAnArtifact = question >= 0
                && String.valueOf(messages.get(question).getContent()).toLowerCase().contains("make an artifact");
        boolean made = messages.subList(question + 1, messages.size()).stream()
                .anyMatch(m -> String.valueOf(m.getToolCalls()).contains("\"create_artifact\""));
        if (offers(tools, "create_artifact") && asksForAnArtifact && !made) {
            return toolCall(aiModel, "create_artifact", JsonNodeFactory.instance.objectNode()
                            .put("title", "Mock artifact").put("kind", "markdown")
                            .put("content", "# Mock artifact\n\nMade by the mock model."),
                    "Making an artifact.");
        }

        // "write a skill" in the question calls write_skill once, when it is offered
        boolean asksForASkill = question >= 0
                && String.valueOf(messages.get(question).getContent()).toLowerCase().contains("write a skill");
        boolean wrote = messages.subList(question + 1, messages.size()).stream()
                .anyMatch(m -> String.valueOf(m.getToolCalls()).contains("\"write_skill\""));
        if (offers(tools, "write_skill") && asksForASkill && !wrote) {
            return toolCall(aiModel, "write_skill", JsonNodeFactory.instance.objectNode()
                            .put("content", "---\nname: mock-skill\ndescription: Use when testing.\n---\n# Mock skill"),
                    "Writing a skill.");
        }

        String mockContent = generateMockGeminiResponse(messages, agentRole);
        // Document Insights requests structured answers, not markdown. Preserve the supplied
        // question IDs so the real job can associate and persist deterministic mock results.
        if (responseJsonSchema != null && responseJsonSchema.path("schema").path("properties").has("completionAnswers")) {
            ObjectNode structured = JsonNodeFactory.instance.objectNode();
            var answers = structured.putArray("completionAnswers");
            var seen = new java.util.HashSet<String>();
            var pattern = java.util.regex.Pattern.compile("\"questionId\"\\s*:\\s*\"([0-9a-fA-F-]{36})\"");
            for (AiModelMessage input : messages) {
                if (input.getContent() == null) continue;
                var ids = pattern.matcher(input.getContent());
                while (ids.find()) {
                    if (seen.add(ids.group(1))) {
                        answers.addObject().put("questionId", ids.group(1))
                                .put("answerText", "MOCK GEMINI RESPONSE: deterministic document insight")
                                .put("answerValue", "Mock insight").put("answerFlagEnum", "OK");
                    }
                }
            }
            mockContent = structured.toString();
        } else if (responseJsonSchema != null) {
            var fields = responseJsonSchema.path("schema").path("properties");
            if (fields.has("answerText") && fields.has("answerFlagEnum") && fields.has("answerValue")) {
                mockContent = JsonNodeFactory.instance.objectNode()
                        .put("answerText", "Mock summary of available answers")
                        .put("answerValue", "Mock summary").put("answerFlagEnum", "OK").toString();
            }
        }

        return CompletionResponse.builder()
                .model(aiModel.getModel())
                .topP(aiModelRequestParams.getTopP())
                .temperature(aiModelRequestParams.getTemperature())
                .maxToken(aiModelRequestParams.getMaxTokens())
                .usage(Usage.builder()
                        .completionTokens(150)
                        .promptTokens(messages.size() * 10)
                        .totalTokens(150 + messages.size() * 10)
                        .build())
                .choices(List.of(Choice.builder()
                        .index(0)
                        .finishReason("stop")
                        .message(AiModelMessage.builder()
                                .role("assistant")
                                .content(mockContent)
                                // Lets the whole reasoning path be exercised without a real API call.
                                .reasoningContent(generateMockReasoning(messages))
                                .build())
                        .build()))
                .build();
    }

    private static boolean offers(List<AiTools> tools, String name) {
        return tools.stream().anyMatch(tool -> tool.getJsonSchema() != null && tool.getJsonSchema().contains("\"" + name + "\""));
    }

    // One call of a tool, then CompletionService runs the real tool
    private static CompletionResponse toolCall(AiModel aiModel, String name, ObjectNode arguments, String content) {
        ObjectNode call = JsonNodeFactory.instance.objectNode();
        call.put("id", "mock-" + name + "-" + UUID.randomUUID());
        call.put("type", "function");
        call.putObject("function").put("name", name).put("arguments", arguments.toString());
        return CompletionResponse.builder().model(aiModel.getModel())
                .usage(Usage.builder().completionTokens(1).promptTokens(1).totalTokens(2).build())
                .choices(List.of(Choice.builder().index(0).finishReason("tool_calls")
                        .message(AiModelMessage.builder().role("assistant").content(content)
                                .toolCalls(JsonNodeFactory.instance.arrayNode().add(call)).build()).build()))
                .build();
    }

    private String generateMockReasoning(List<AiModelMessage> messages) {
        String lastUserMessage = messages.stream()
                .filter(m -> "user".equals(m.getRole()))
                .map(AiModelMessage::getContent)
                .filter(c -> c != null && !c.isBlank())
                .reduce((first, second) -> second)
                .orElse("the request");

        return "**Mock reasoning**\n\nLooking at the question, I need to work out what is being asked.\n\n"
                + "The user said: \"" + abbreviate(lastUserMessage) + "\"\n\n"
                + "There are " + messages.size() + " message(s) of context. "
                + "This is a mock model, so no real reasoning happened - this text exists to verify "
                + "that reasoning is captured, persisted and rendered separately from the answer.";
    }

    private static String abbreviate(String text) {
        return text.length() <= 120 ? text : text.substring(0, 120) + "...";
    }

    @Override
    public ModerationResponse askModeration(String message, String apiKey, AiModel aiModel) {
        logger.info("MOCK GEMINI: Moderation check");
        return null;
    }

    @Override
    public RerankResponse askRerank(List<String> documents, String query, AiModel aiModel, String apiKey) {
        logger.info("MOCK GEMINI: Reranking not supported");
        return null;
    }

    @Override
    public Set<String> getSupportedApiTypeNames() {
        return supportedApiType;
    }

    @Override
    public boolean supports(String apiTypeName) {
        return getSupportedApiTypeNames().contains(apiTypeName);
    }

    // Helper methods
    private List<Double> generateMockEmbedding(int dimensions) {
        List<Double> embedding = new java.util.ArrayList<>();
        for (int i = 0; i < dimensions; i++) {
            embedding.add(Math.sin(i + 1) * 0.05); // Stable non-zero vector: reproducible mock retrieval
        }
        return embedding;
    }

    private String generateMockGeminiResponse(List<AiModelMessage> messages, String agentRole) {
        String lastUserMessage = messages.stream()
                .filter(m -> "user".equals(m.getRole()))
                .reduce((first, second) -> second)
                .map(AiModelMessage::getContent)
                .orElse("query");

        return String.format(
                "**MOCK GEMINI RESPONSE FOR PERFORMANCE TESTING**\n\n" +
                        "Your question: \"%s\"\n\n" +
                        "This is an instant mock response simulating Gemini 2.0 Flash behavior. " +
                        "In production, this would be processed by the actual Google Gemini API. " +
                        "The response is generated instantly to test the performance of other system components " +
                        "like document retrieval, embedding search, reranking, and frontend rendering.\n\n" +
                        "**Benefits of Mock Testing:**\n" +
                        "- Zero API costs\n" +
                        "- Instant responses (no network latency)\n" +
                        "- Consistent output for benchmarking\n" +
                        "- Test system under load without rate limits\n\n" +
                        "**Agent Role:** %s",
                lastUserMessage.substring(0, Math.min(100, lastUserMessage.length())),
                agentRole != null ? agentRole : "Not specified"
        );
    }
}
