package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations;

import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.spec.McpSchema;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/** One session per operation. Only the connection service resolves registered destinations. */
@Service
public class McpClientService {
    public record Tool(String name, String description, Map<String, Object> inputSchema) {}
    public record Result(boolean isError, List<String> text, Object structuredContent) {}

    public List<Tool> discover(URI endpoint, String bearer) throws GendoxException {
        return withClient(endpoint, bearer, client -> {
            List<Tool> tools = new ArrayList<>();
            String cursor = null;
            for (int page = 0; page < 10; page++) {
                var response = client.listTools(cursor);
                for (var tool : response.tools()) {
                    tools.add(new Tool(tool.name(), tool.description(), tool.inputSchema()));
                }
                cursor = response.nextCursor();
                if (cursor == null || cursor.isBlank()) return tools;
            }
            throw new IllegalStateException("Tool catalog exceeds the page limit");
        });
    }

    public Result call(URI endpoint, String bearer, String name, Map<String, Object> arguments) throws GendoxException {
        return withClient(endpoint, bearer, client -> {
            var response = client.callTool(new McpSchema.CallToolRequest(name, arguments, null));
            var text = response.content().stream()
                    .filter(McpSchema.TextContent.class::isInstance)
                    .map(McpSchema.TextContent.class::cast)
                    .map(McpSchema.TextContent::text).toList();
            return new Result(Boolean.TRUE.equals(response.isError()), text, response.structuredContent());
        });
    }

    private <T> T withClient(URI endpoint, String bearer, Function<McpSyncClient, T> operation) throws GendoxException {
        try {
            var request = HttpRequest.newBuilder().timeout(Duration.ofSeconds(30));
            if (bearer != null) request.header("Authorization", "Bearer " + bearer);
            var transport = HttpClientStreamableHttpTransport.builder(endpoint.getScheme() + "://" + endpoint.getRawAuthority())
                    .endpoint(endpoint.getRawPath())
                    .requestBuilder(request)
                    .customizeClient(builder -> builder.followRedirects(HttpClient.Redirect.NEVER))
                    .openConnectionOnStartup(false)
                    .resumableStreams(false)
                    .maxResponseSize(1_048_576)
                    .connectTimeout(Duration.ofSeconds(5))
                    .build();
            try (var client = McpClient.sync(transport)
                    .initializationTimeout(Duration.ofSeconds(10))
                    .requestTimeout(Duration.ofSeconds(30))
                    .enableCallToolSchemaCaching(false).build()) {
                client.initialize();
                return operation.apply(client);
            }
        } catch (RuntimeException failure) {
            // Provider errors can contain private payloads. A failed write may already have run.
            throw new GendoxException("MCP_REQUEST_FAILED", "Remote tool request failed. Check the connection before retrying.",
                    HttpStatus.BAD_GATEWAY);
        }
    }
}
