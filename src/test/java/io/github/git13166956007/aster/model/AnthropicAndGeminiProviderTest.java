package io.github.git13166956007.aster.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.agent.ModelStreamListener;
import io.github.git13166956007.aster.provider.anthropic.AnthropicChatModel;
import io.github.git13166956007.aster.provider.deepseek.ModelConfigurationException;
import io.github.git13166956007.aster.provider.gemini.GeminiChatModel;
import io.github.git13166956007.aster.tool.ToolDefinition;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class AnthropicAndGeminiProviderTest {
    private final ObjectMapper mapper = new ObjectMapper();
    private HttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
    }

    @Test
    void anthropicRoutesCompletionStreamingAndToolUse() throws Exception {
        AtomicReference<String> keyHeader = new AtomicReference<>();
        AtomicReference<String> bodyRef = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            keyHeader.set(exchange.getRequestHeaders().getFirst("x-api-key"));
            String reqBody = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            bodyRef.set(reqBody);
            boolean streaming = reqBody.contains("\"stream\":true");
            String response = streaming
                    ? "event: message_start\ndata: {\"type\":\"message_start\",\"message\":{\"usage\":{\"input_tokens\":12}}}\n\n"
                    + "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":0,\"delta\":{\"type\":\"text_delta\",\"text\":\"Hi Claude\"}}\n\n"
                    + "event: content_block_start\ndata: {\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"tool_use\",\"id\":\"tu_1\",\"name\":\"time_now\"}}\n\n"
                    + "event: content_block_delta\ndata: {\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"input_json_delta\",\"partial_json\":\"{\\\"tz\\\":\\\"UTC\\\"}\"}}\n\n"
                    + "event: message_delta\ndata: {\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"tool_use\"},\"usage\":{\"output_tokens\":8}}\n\n"
                    : "{\"content\":[{\"type\":\"text\",\"text\":\"Hello Claude\"}],\"stop_reason\":\"end_turn\",\"usage\":{\"input_tokens\":5,\"output_tokens\":3}}";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", streaming ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        ModelRegistry registry = newRegistry();
        ModelRouter router = new ModelRouter(registry, mapper);
        assertTrue(registry.providerIds().contains("anthropic"));

        ModelProfile profile = registry.create("Claude", "anthropic", baseUrl, "claude-mock",
                "sk-ant-mock-123", "", 0, true, false, true, true, true, 200000,
                null, null, 1024, null, null, 30, null, null, "disabled", null, null);

        ModelResponse complete = router.complete(
                List.of(ChatMessage.system("be concise"), ChatMessage.user("hi")),
                List.of(), null, profile.id());
        assertEquals("Hello Claude", complete.content());
        assertEquals("sk-ant-mock-123", keyHeader.get());
        JsonNode reqJson = mapper.readTree(bodyRef.get());
        assertEquals("be concise", reqJson.path("system").asText());

        ToolDefinition tool = new ToolDefinition("time_now", "time",
                (ObjectNode) mapper.readTree("{\"type\":\"object\"}"));
        StringBuilder streamed = new StringBuilder();
        ModelResponse streamResp = router.stream(List.of(ChatMessage.user("time?")), List.of(tool), null, profile.id(),
                new ModelStreamListener() {
                    @Override public void onText(String delta) { streamed.append(delta); }
                });
        assertEquals("Hi Claude", streamed.toString());
        assertEquals(1, streamResp.toolCalls().size());
        assertEquals("time_now", streamResp.toolCalls().get(0).name());
        assertEquals("UTC", streamResp.toolCalls().get(0).arguments().path("tz").asText());
        assertEquals(20, streamResp.totalTokens());
    }

    @Test
    void geminiRoutesCompletionAndStreaming() throws Exception {
        AtomicReference<String> keyHeader = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1beta/models/", exchange -> {
            keyHeader.set(exchange.getRequestHeaders().getFirst("x-goog-api-key"));
            boolean streaming = exchange.getRequestURI().getPath().contains("streamGenerateContent");
            String response = streaming
                    ? "data: {\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hi Gemini\"}]},\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":4,\"candidatesTokenCount\":2,\"totalTokenCount\":6}}\n\n"
                    : "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"Hello Gemini\"},{\"functionCall\":{\"name\":\"time_now\",\"args\":{\"tz\":\"UTC\"}}}]},\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":4,\"candidatesTokenCount\":2,\"totalTokenCount\":6}}";
            byte[] bytes = response.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", streaming ? "text/event-stream" : "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1beta";
        ModelRegistry registry = newRegistry();
        ModelRouter router = new ModelRouter(registry, mapper);
        assertTrue(registry.providerIds().contains("gemini"));

        ModelProfile profile = registry.create("Gemini", "gemini", baseUrl, "gemini-mock",
                "gem-mock-456", "", 0, true, false, true, true, true, 128000,
                null, null, 1024, null, null, 30, null, null, "disabled", null, null);

        ModelResponse complete = router.complete(List.of(ChatMessage.user("hi")), List.of(), null, profile.id());
        assertEquals("Hello Gemini", complete.content());
        assertEquals("gem-mock-456", keyHeader.get());
        assertEquals(1, complete.toolCalls().size());
        assertEquals("time_now", complete.toolCalls().get(0).name());

        StringBuilder streamed = new StringBuilder();
        ModelResponse streamResp = router.stream(List.of(ChatMessage.user("hi")), List.of(), null, profile.id(),
                new ModelStreamListener() {
                    @Override public void onText(String delta) { streamed.append(delta); }
                });
        assertEquals("Hi Gemini", streamed.toString());
        assertEquals(6, streamResp.totalTokens());
    }

    @Test
    void validatesMissingApiKeyAndInvalidBaseUrl() {
        assertThrows(ModelConfigurationException.class, () ->
                new AnthropicChatModel(mapper, "ftp://bad", "k", "m", "", 0, null, null, null, 30, null));
        assertThrows(ModelConfigurationException.class, () ->
                new AnthropicChatModel(mapper, "https://api.anthropic.com/v1", "", "m", "", 0, null, null, null, 30, null)
                        .complete(List.of(ChatMessage.user("hi")), List.of()));
        assertThrows(ModelConfigurationException.class, () ->
                new GeminiChatModel(mapper, "ftp://bad", "k", "m", "", 0, null, null, null, 30));
        assertThrows(ModelConfigurationException.class, () ->
                new GeminiChatModel(mapper, "https://generativelanguage.googleapis.com/v1beta", "", "m", "", 0, null, null, null, 30)
                        .complete(List.of(ChatMessage.user("hi")), List.of()));
        assertFalse(false);
    }

    private ModelRegistry newRegistry() {
        return new ModelRegistry(new InMemoryModelProfileStore(),
                "https://api.deepseek.com", "deepseek", "deepseek-v4-flash", "mock", "", 0);
    }
}
