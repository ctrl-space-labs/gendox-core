package dev.ctrlspace.gendox.gendoxcoreapi.ai.engine.tools.engine;

import dev.ctrlspace.gendox.gendoxcoreapi.model.AiTools;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxErrorResponse;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxRuntimeException;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.ToolsHandlerAdvice;
import io.micrometer.observation.annotation.Observed;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

@Component
public class AiToolRegistry {

    private static final Logger logger = LoggerFactory.getLogger(AiToolRegistry.class);

    private final Map<String, AiToolHandler> handlersByName;
    private final ObjectMapper objectMapper;
    private final ToolsHandlerAdvice toolsHandlerAdvice;

    public AiToolRegistry(List<AiToolHandler> handlers,
                          ObjectMapper objectMapper,
                          ToolsHandlerAdvice toolsHandlerAdvice) {
        this.handlersByName = handlers.stream()
                .collect(Collectors.toMap(
                        AiToolHandler::getName,
                        Function.identity()
                ));
        this.objectMapper = objectMapper;
        this.toolsHandlerAdvice = toolsHandlerAdvice;
    }

    /** A handler offered to this completion alone. Never saved on an agent or added to the global catalog. */
    public static final class BoundTool extends AiTools {
        private final transient AiToolHandler handler;

        private BoundTool(AiToolHandler handler, String schema, boolean requiresApproval) {
            this.handler = handler;
            setType("function");
            setJsonSchema(schema);
            setRequiresApproval(requiresApproval);
        }
    }

    public AiTools bind(AiToolHandler handler, boolean requiresApproval) {
        String schema = buildOpenAiToolDefinition(handler).get("function").toString();
        return new BoundTool(handler, schema, requiresApproval);
    }

    @Observed(name = "AiToolRegistry.execute",
            contextualName = "AiToolRegistry#execute")
    public JsonNode execute(String toolName, JsonNode args, ToolExecutionContext context) {
        AiToolHandler handler = context.toolDefinition() instanceof BoundTool bound
                && bound.handler.getName().equals(toolName) ? bound.handler : handlersByName.get(toolName);
        logger.info("AiToolRegistry.execute: toolName={}, parentThreadId={}",
                toolName,
                Optional.ofNullable(context.parentMessage()).map(m -> m.getThreadId()).orElse(null));

        if (handler == null) {
            // Tools without a handler run on the client; ToolExecutionService never sends them here
            throw new GendoxRuntimeException(HttpStatus.BAD_REQUEST, "AI_TOOL_NOT_FOUND", "No handler for tool " + toolName);
        }

        JsonNode parametersSchema = safeSchema(handler);

        try {
            return handler.execute(args, context);
        } catch (GendoxException e) {
            if ("DEEP_THINKING_CANCELLED".equals(e.getErrorCode())) {
                throw new GendoxRuntimeException(e.getHttpStatus(), e.getErrorCode(), e.getMessage(), e);
            }
            logger.error("Failed to execute tool {}, for project {}.",
                    toolName,
                    Optional.ofNullable(context.project()).map(p -> p.getId().toString()).orElse("no-project"));

            return objectMapper.valueToTree(toolsHandlerAdvice.handleToolException(e, toolName, args, parametersSchema));
        } catch (Exception e) {
            logger.error("Unexpected error while executing tool {}, for project {}.",
                    toolName,
                    Optional.ofNullable(context.project()).map(p -> p.getId().toString()).orElse("no-project"));

            return objectMapper.valueToTree(toolsHandlerAdvice.handleToolException(e, toolName, args, parametersSchema));
        }
    }

    public boolean supports(String toolName) {
        return handlersByName.containsKey(toolName);
    }

    /**
     * The function definition ({@code name}, {@code description}, {@code parameters}) of a built-in
     * tool, in the shape of {@code ai_tools.json_schema}. Lets a completion offer a tool the agent has
     * no row for: read_skill, and the tools a skill lists in {@code allowed-tools}.
     */
    public Optional<String> getDefinition(String toolName) {
        return Optional.ofNullable(handlersByName.get(toolName))
                .map(handler -> buildOpenAiToolDefinition(handler).get("function").toString());
    }

    /** Every built-in tool, sorted by name: what a skill may list in {@code allowed-tools}. */
    public List<AiToolHandler> getHandlers() {
        return handlersByName.values().stream()
                .sorted(java.util.Comparator.comparing(AiToolHandler::getName))
                .toList();
    }

    /**
     * All tools, ready to send to OpenAI as "tools".
     * Delegates to the allowedToolNames variant using all registered tool names.
     */
    public ArrayNode getOpenAiToolDefinitions() {
        Set<String> allToolNames = handlersByName.keySet();
        return getOpenAiToolDefinitions(allToolNames);
    }

    public ArrayNode getOpenAiToolDefinitions(String allowedToolNames) {
        return getOpenAiToolDefinitions(List.of(allowedToolNames));
    }

    /**
     * Only tools whose names are in allowedToolNames.
     */
    public ArrayNode getOpenAiToolDefinitions(Iterable<String> allowedToolNames) {
        ArrayNode toolsArray = objectMapper.createArrayNode();

        for (String name : allowedToolNames) {
            AiToolHandler handler = handlersByName.get(name);
            if (handler == null) {
                // you can choose to throw instead of skipping, if you prefer
                continue;
            }
            toolsArray.add(buildOpenAiToolDefinition(handler));
        }

        return toolsArray;
    }

    private ObjectNode buildOpenAiToolDefinition(AiToolHandler handler) {
        ObjectNode toolNode = objectMapper.createObjectNode();
        toolNode.put("type", "function");

        ObjectNode functionNode = objectMapper.createObjectNode();
        functionNode.put("name", handler.getName());
        functionNode.put("description", handler.getDescription());
        functionNode.set("parameters", handler.getParametersSchema());

        toolNode.set("function", functionNode);
        return toolNode;
    }

    /** Safely fetches the handler's parameter schema; returns {@code null} on any error. */
    private JsonNode safeSchema(AiToolHandler handler) {
        if (handler == null) return null;
        try {
            return handler.getParametersSchema();
        } catch (Exception e) {
            logger.warn("Could not fetch parameters schema from handler '{}': {}", handler.getName(), e.getMessage());
            return null;
        }
    }
}