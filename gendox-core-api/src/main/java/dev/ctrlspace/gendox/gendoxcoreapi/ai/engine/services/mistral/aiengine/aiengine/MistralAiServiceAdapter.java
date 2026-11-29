package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.mistral.aiengine.aiengine;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.json.JsonMapper;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.streaming.CompletionDelta;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.streaming.ProviderStreamClient;
import java.util.function.Consumer;
import tools.jackson.databind.node.ObjectNode;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.converters.MistralCompletionResponseConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.converters.MistralEmbeddingResponseConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.converters.MistralModerationResponseConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.converters.ToolDtoConverter;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.generic.*;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.mistral.request.MistralCompletionRequest;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.mistral.request.MistralEmbedRequest;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.mistral.request.MistralModerationRequest;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.mistral.response.MistralCompletionResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.mistral.response.MistralEmbedResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.model.dtos.mistral.response.MistralModerationResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.services.AiModelApiAdapterService;
import dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.utils.constants.MistralConfig;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiModel;
import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import org.apache.logging.log4j.util.Strings;
import org.jetbrains.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestTemplate;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@Service
public class MistralAiServiceAdapter implements AiModelApiAdapterService {
    Logger logger = LoggerFactory.getLogger(MistralAiServiceAdapter.class);
    private Set<String> supportedApiTypeNames = Set.of("MISTRAL_AI_API");
    private RestTemplate restTemplate;
    // Reads the streamed frames; the non-streaming path keeps using the RestTemplate's converters
    @Autowired
    private ToolDtoConverter toolDtoConverter;
    private ObjectMapper objectMapper;
    private MistralEmbeddingResponseConverter mistralEmbeddingResponseConverter;
    private MistralCompletionResponseConverter mistralCompletionResponseConverter;
    private MistralModerationResponseConverter mistralModerationResponseConverter;

    @Autowired
    public MistralAiServiceAdapter(RestTemplate restTemplate,
                                   MistralEmbeddingResponseConverter mistralEmbeddingResponseConverter,
                                   MistralCompletionResponseConverter mistralCompletionResponseConverter,
                                   MistralModerationResponseConverter mistralModerationResponseConverter,
                                   ToolDtoConverter toolDtoConverter) {
        this.restTemplate = restTemplate;
        this.mistralEmbeddingResponseConverter = mistralEmbeddingResponseConverter;
        this.mistralCompletionResponseConverter = mistralCompletionResponseConverter;
        this.mistralModerationResponseConverter = mistralModerationResponseConverter;
        this.toolDtoConverter = toolDtoConverter;
    }

    private HttpHeaders buildHeader(String apiKey) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.parseMediaType(MistralConfig.MEDIA_TYPE));
        headers.add(MistralConfig.AUTHORIZATION, MistralConfig.BEARER + apiKey);
        return headers;
    }

    public MistralEmbedResponse getEmbeddingResponse(MistralEmbedRequest embeddingRequestHttpEntity, AiModel aiModel, String apiKey) {
        String embeddingsApiUrl = aiModel.getUrl();
        ResponseEntity<MistralEmbedResponse> responseEntity = restTemplate.postForEntity(
                embeddingsApiUrl,
                new HttpEntity<>(embeddingRequestHttpEntity, buildHeader(apiKey)),
                MistralEmbedResponse.class);

        return responseEntity.getBody();
    }

    public MistralCompletionResponse getCompletionResponse(MistralCompletionRequest completionRequestHttpEntity, AiModel aiModel, String apiKey) {
        String completionsApiUrl = aiModel.getUrl();
        ResponseEntity<MistralCompletionResponse> responseEntity = restTemplate.postForEntity(
                completionsApiUrl,
                new HttpEntity<>(completionRequestHttpEntity, buildHeader(apiKey)),
                MistralCompletionResponse.class);

        return responseEntity.getBody();
    }

    public MistralModerationResponse getModerationResponse(MistralModerationRequest moderationRequest, AiModel aiModel, String apiKey) {
        String moderationApiUrl = aiModel.getUrl();
        ResponseEntity<MistralModerationResponse> responseEntity = restTemplate.postForEntity(
                moderationApiUrl,
                new HttpEntity<>(moderationRequest, buildHeader(apiKey)),
                MistralModerationResponse.class);

        return responseEntity.getBody();

    }


    @Override
    public EmbeddingResponse askEmbedding(EmbeddingMessage embeddingMessage, AiModel aiModel, String apiKey) {
        MistralEmbedResponse mistralEmbedResponse = this.getEmbeddingResponse((MistralEmbedRequest.builder()
                        .model(aiModel.getModel())
                        .input(embeddingMessage.getMessages())
                        .build()),
                aiModel,
                apiKey);

        EmbeddingResponse embeddingResponse = mistralEmbeddingResponseConverter.mistraltoEmbeddingResponse(mistralEmbedResponse);
        return embeddingResponse;


    }

    @Override
    public CompletionResponse askCompletion(List<AiModelMessage> messages, String agentRole, AiModel aiModel, AiModelRequestParams aiModelRequestParams, String apiKey, List<AiTools> tools, String toolChoice, @Nullable ObjectNode responseJsonSchema) {
        return askCompletion(messages, agentRole, aiModel, aiModelRequestParams, apiKey, tools, toolChoice, responseJsonSchema, null);
    }

    /** @param deltas receives the tokens as they arrive; null sends an ordinary (non-streaming) request */
    @Override
    public CompletionResponse askCompletion(List<AiModelMessage> messages, String agentRole, AiModel aiModel, AiModelRequestParams aiModelRequestParams, String apiKey, List<AiTools> tools, String toolChoice, @Nullable ObjectNode responseJsonSchema,
                                            @Nullable Consumer<CompletionDelta> deltas) {
        if (Strings.isNotEmpty(agentRole)) {
            messages.add(0, AiModelMessage.builder().role("system").content(agentRole).build());
        }

        List<MistralCompletionRequest.MistralMessage> mistralMessages = messages.stream()
                .map(m -> MistralCompletionRequest.MistralMessage.builder()
                        .role(m.getRole())
                        .content(m.getContent())
                        .thinking(aiModel.getId().equals(m.getAiModelId()) ? m.getReasoningContent() : null)
                        .tool_calls(m.getToolCalls())
                        .tool_call_id(m.getToolCallId())
                        .name(toolName(m))
                        .build())
                .toList();

        MistralCompletionRequest.MistralCompletionRequestBuilder completionRequestBuilder = MistralCompletionRequest.builder()
                .model(aiModel.getModel())
                .messages(mistralMessages);

        if (tools != null && !tools.isEmpty()) {
            completionRequestBuilder
                    .tools(tools.stream().map(toolDtoConverter::toToolDto).toList())
                    .tool_choice(Optional.ofNullable(toolChoice).orElse("auto"));
        }

        if (responseJsonSchema != null) {
            completionRequestBuilder.response_format(toResponseFormat(responseJsonSchema));
        }

        if (aiModel.getSupportsReasoning()) {
            String effort = aiModelRequestParams.getReasoningEffort() != null
                    ? aiModelRequestParams.getReasoningEffort()
                    : aiModel.getDefaultReasoningEffort();
            if (effort != null) {
                completionRequestBuilder.reasoning_effort(effort);
            }
        }

        MistralCompletionRequest completionRequest = completionRequestBuilder.build();
        MistralCompletionResponse mistralCompletionResponse;
        if (deltas == null) {
            mistralCompletionResponse = this.getCompletionResponse(completionRequest, aiModel, apiKey);
        } else {
            mistralCompletionResponse = ProviderStreamClient.complete(restTemplate, objectMapper, aiModel.getUrl(), buildHeader(apiKey),
                    completionRequest, ProviderStreamClient.Protocol.MISTRAL, MistralCompletionResponse.class, deltas);
        }
        CompletionResponse completionResponse = mistralCompletionResponseConverter.toCompletionResponse(mistralCompletionResponse);

        return completionResponse;
    }

    // Callers pass OpenAI's { name, schema } wrapper, the shape Mistral's json_schema takes as well
    @SuppressWarnings("unchecked")
    static MistralCompletionRequest.ResponseFormat toResponseFormat(ObjectNode responseJsonSchema) {
        boolean wrapped = responseJsonSchema.has("schema") && responseJsonSchema.get("schema").isObject();
        JsonNode schema = wrapped ? responseJsonSchema.get("schema") : responseJsonSchema;
        String name = wrapped && responseJsonSchema.hasNonNull("name") ? responseJsonSchema.get("name").asString() : "response";
        return MistralCompletionRequest.ResponseFormat.builder()
                .type("json_schema")
                .json_schema(MistralCompletionRequest.ResponseFormat.JsonSchema.builder()
                        .name(name)
                        .schema(JsonMapper.shared().convertValue(schema, Map.class))
                        .build())
                .build();
    }



    // Mistral takes a name only on tool results
    private static String toolName(AiModelMessage message) {
        if (!"tool".equals(message.getRole())) {
            return null;
        }
        return message.getName();
    }

    @Override
    public Set<String> getSupportedApiTypeNames() {
        return supportedApiTypeNames;
    }

    @Override
    public ModerationResponse askModeration(String message, String apiKey, AiModel aiModel) {
       MistralModerationResponse mistralModerationResponse = this.getModerationResponse(
                MistralModerationRequest.builder()
                        .model(aiModel.getModel())
                        .input(message)
                        .build(),
                aiModel,
               apiKey);

        ModerationResponse moderationResponse = mistralModerationResponseConverter.toModerationResponse(mistralModerationResponse);
        return moderationResponse;

    }

    @Override
    public RerankResponse askRerank(List<String> documents, String query, AiModel aiModel, String apiKey) {
        return null;
    }

    @Override
    public boolean supports(String apiTypeName) {
        return supportedApiTypeNames.contains(apiTypeName);
    }
}
