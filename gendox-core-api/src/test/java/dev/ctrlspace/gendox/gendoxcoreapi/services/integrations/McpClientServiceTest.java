package dev.ctrlspace.gendox.gendoxcoreapi.services.integrations;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.ctrlspace.gendox.gendoxcoreapi.exceptions.GendoxException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.*;

class McpClientServiceTest {
    private final McpClientService client = new McpClientService();
    private final List<String> calls = new CopyOnWriteArrayList<>();
    private HttpServer server;
    private URI endpoint;

    @BeforeEach
    void start() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp/v1", this::reply);
        server.start();
        endpoint = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/mcp/v1");
    }

    @AfterEach
    void stop() {
        server.stop(0);
    }

    @Test
    void discoversPagesInOneAuthenticatedSession() throws Exception {
        var tools = client.discover(endpoint, "example");
        assertEquals(List.of("first", "second"), tools.stream().map(McpClientService.Tool::name).toList());
        assertEquals(List.of("initialize", "notifications/initialized", "tools/list", "tools/list"), calls);
    }

    @Test
    void executesOnceAndReturnsOnlyToolDataFromEventStream() throws Exception {
        var result = client.call(endpoint, "example", "lookup", Map.of("q", "hello"));
        assertEquals(new McpClientService.Result(false, List.of("hello"), Map.of("count", 1)), result);
        assertEquals(List.of("initialize", "notifications/initialized", "tools/call"), calls);
    }

    @Test
    void neverForwardsCredentialsOnRedirect() {
        server.createContext("/redirect", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Location", endpoint.toString());
                exchange.sendResponseHeaders(307, -1);
            }
        });
        assertThrows(GendoxException.class, () -> client.discover(endpoint.resolve("/redirect"), "example"));
        assertTrue(calls.isEmpty());
    }

    @Test
    void remoteFailureIsSanitizedAndNeverReplayed() {
        var error = assertThrows(GendoxException.class, () -> client.call(endpoint, "example", "write", Map.of()));
        assertEquals("MCP_REQUEST_FAILED", error.getErrorCode());
        assertFalse(error.getMessage().contains("private"));
        assertEquals(1, calls.stream().filter("tools/call"::equals).count());
    }

    private void reply(HttpExchange exchange) throws IOException {
        try (exchange) {
            if (!"POST".equals(exchange.getRequestMethod())) {
                exchange.sendResponseHeaders(405, -1);
                return;
            }
            var json = JsonMapper.shared().readTree(exchange.getRequestBody());
            String method = json.path("method").asString();
            calls.add(method);
            var headers = exchange.getRequestHeaders();
            if (!"Bearer example".equals(headers.getFirst("Authorization"))
                    || (!method.equals("initialize") && !"session".equals(headers.getFirst("Mcp-Session-Id")))) {
                exchange.sendResponseHeaders(401, -1);
                return;
            }
            var params = json.path("params");
            Object result;
            switch (method) {
                case "initialize" -> {
                    exchange.getResponseHeaders().set("Mcp-Session-Id", "session");
                    result = Map.of("protocolVersion", params.path("protocolVersion"), "capabilities", Map.of("tools", Map.of()),
                            "serverInfo", Map.of("name", "test", "version", "1"));
                }
                case "notifications/initialized" -> {
                    exchange.sendResponseHeaders(202, -1);
                    return;
                }
                case "tools/list" -> {
                    boolean next = "more".equals(params.path("cursor").asString(""));
                    var tool = Map.of("name", next ? "second" : "first", "inputSchema", Map.of("type", "object"));
                    result = next ? Map.of("tools", List.of(tool)) : Map.of("tools", List.of(tool), "nextCursor", "more");
                }
                default -> result = Map.of("content", List.of(Map.of("type", "text", "text", params.path("arguments").path("q").asString(""))),
                        "_meta", Map.of("internal", "private"), "structuredContent", Map.of("count", 1));
            }
            boolean fail = "write".equals(params.path("name").asString(""));
            String body = JsonMapper.shared().writeValueAsString(Map.of("jsonrpc", "2.0", "id", json.get("id"),
                    fail ? "error" : "result", fail ? Map.of("code", -32000, "message", "private") : result));
            boolean stream = method.equals("tools/call");
            exchange.getResponseHeaders().set("Content-Type", stream ? "text/event-stream" : "application/json");
            if (stream) body = "event: message\ndata: " + body + "\n\n";
            exchange.sendResponseHeaders(200, 0);
            exchange.getResponseBody().write(body.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        }
    }
}
