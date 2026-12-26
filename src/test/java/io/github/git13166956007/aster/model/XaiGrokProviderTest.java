package io.github.git13166956007.aster.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.FailureMessage;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.agent.ModelStreamListener;
import io.github.git13166956007.aster.attachment.AttachmentService;
import io.github.git13166956007.aster.attachment.ChatAttachment;
import io.github.git13166956007.aster.provider.deepseek.ModelConfigurationException;
import io.github.git13166956007.aster.provider.openai.OpenAiCompatibleChatModel;
import io.github.git13166956007.aster.tool.ToolDefinition;
import java.io.OutputStream;
import java.net.ConnectException;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class XaiGrokProviderTest {
    private static final String MOCK_API_KEY = "xai-test-mock-key-123";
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
    void registersXaiProviderAndRoutesCompletionWithAuthHeaderAndModelId() throws Exception {
        AtomicReference<String> pathRef = new AtomicReference<>();
        AtomicReference<String> authRef = new AtomicReference<>();
        AtomicReference<String> bodyRef = new AtomicReference<>();

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            pathRef.set(exchange.getRequestURI().getPath());
            authRef.set(exchange.getRequestHeaders().getFirst("Authorization"));
            bodyRef.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            String responseJson = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"hello from mock grok\"},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":10,\"completion_tokens\":5,\"total_tokens\":15}}";
            byte[] bytes = responseJson.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        ModelRegistry registry = newRegistry();
        ModelRouter router = new ModelRouter(registry, mapper);
        assertTrue(registry.providerIds().contains("xai"));

        ModelProfile profile = registry.create("Grok (xAI)", "xai", baseUrl, "grok-4.7",
                MOCK_API_KEY, "", 0, true, true, true, true, false, 128000,
                null, null, null, null, null, 30, null, null, "disabled", null, null);

        ModelResponse response = router.complete(List.of(ChatMessage.user("hi")), List.of(), null, profile.id());

        assertEquals("hello from mock grok", response.content());
        assertEquals("/v1/chat/completions", pathRef.get());
        assertEquals("Bearer " + MOCK_API_KEY, authRef.get());
        JsonNode requestJson = mapper.readTree(bodyRef.get());
        assertEquals("grok-4.7", requestJson.path("model").asText());
        assertFalse(requestJson.path("stream").asBoolean());
    }

    @Test
    void streamsSseChunksAndParsesToolCallsForXai() throws Exception {
        AtomicReference<String> bodyRef = new AtomicReference<>();
        String sse = ""
                + "data: {\"choices\":[{\"delta\":{\"content\":\"Hello \"}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"content\":\"Grok\"},\"finish_reason\":\"stop\"}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"call_1\",\"type\":\"function\",\"function\":{\"name\":\"time_now\",\"arguments\":\"{\\\"tz\\\":\\\"\"}}]}}]}\n\n"
                + "data: {\"choices\":[{\"delta\":{\"tool_calls\":[{\"index\":0,\"function\":{\"arguments\":\"UTC\\\"}\"}}]},\"finish_reason\":\"tool_calls\"}]}\n\n"
                + "data: [DONE]\n\n";

        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/chat/completions", exchange -> {
            bodyRef.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = sse.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        ModelRegistry registry = newRegistry();
        ModelRouter router = new ModelRouter(registry, mapper);
        ModelProfile profile = registry.create("Grok (xAI)", "xai", baseUrl, "grok-4.7",
                MOCK_API_KEY, "", 0, true, true, true, true, false, 128000,
                null, null, null, null, null, 30, null, null, "disabled", null, null);

        ToolDefinition tool = new ToolDefinition("time_now", "Get current time",
                (ObjectNode) mapper.readTree("{\"type\":\"object\",\"properties\":{\"tz\":{\"type\":\"string\"}}}"));
        StringBuilder streamed = new StringBuilder();
        ModelResponse response = router.stream(List.of(ChatMessage.user("what time?")), List.of(tool), null, profile.id(),
                new ModelStreamListener() {
                    @Override
                    public void onText(String delta) {
                        streamed.append(delta);
                    }
                });

        JsonNode req = mapper.readTree(bodyRef.get());
        assertTrue(req.path("stream").asBoolean());
        assertEquals("auto", req.path("tool_choice").asText());
        assertEquals("time_now", req.path("tools").path(0).path("function").path("name").asText());
        assertEquals("Hello Grok", streamed.toString());
        assertEquals("Hello Grok", response.content());
        assertEquals(1, response.toolCalls().size());
        assertEquals("call_1", response.toolCalls().get(0).id());
        assertEquals("time_now", response.toolCalls().get(0).name());
        assertEquals("UTC", response.toolCalls().get(0).arguments().path("tz").asText());
    }

    @Test
    void handlesMissingApiKeyAndInvalidBaseUrl() {
        assertThrows(ModelConfigurationException.class, () ->
                new OpenAiCompatibleChatModel(mapper, "xai", "ftp://api.x.ai/v1", MOCK_API_KEY, "grok-4.7", "", 0));
        assertThrows(ModelConfigurationException.class, () ->
                new OpenAiCompatibleChatModel(mapper, "xai", "not-a-url", MOCK_API_KEY, "grok-4.7", "", 0));

        OpenAiCompatibleChatModel model = new OpenAiCompatibleChatModel(
                mapper, "xai", "https://api.x.ai/v1", "", "grok-4.7", "", 0);
        ModelConfigurationException exception = assertThrows(ModelConfigurationException.class, () ->
                model.complete(List.of(ChatMessage.user("hi")), List.of()));
        assertTrue(exception.getMessage().contains("API key is not configured"));
    }

    @Test
    void mapsAuthNotFoundRateLimitAndRedactsApiKey() throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<Integer> statusRef = new AtomicReference<>(401);
        AtomicReference<String> errorBodyRef = new AtomicReference<>(
                "{\"error\":\"invalid Bearer " + MOCK_API_KEY + "\"}");
        server.createContext("/v1/chat/completions", exchange -> {
            byte[] bytes = errorBodyRef.get().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(statusRef.get(), bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        OpenAiCompatibleChatModel client = new OpenAiCompatibleChatModel(
                mapper, "xai", baseUrl, MOCK_API_KEY, "grok-missing", "", 0);

        ModelConfigurationException authErr = assertThrows(ModelConfigurationException.class, () ->
                client.complete(List.of(ChatMessage.user("hi")), List.of()));
        assertTrue(authErr.getMessage().contains("authentication failed"));
        assertFalse(authErr.getMessage().contains(MOCK_API_KEY));

        statusRef.set(404);
        ModelConfigurationException notFoundErr = assertThrows(ModelConfigurationException.class, () ->
                client.complete(List.of(ChatMessage.user("hi")), List.of()));
        assertTrue(notFoundErr.getMessage().contains("model or endpoint not found"));

        statusRef.set(429);
        IllegalStateException rateLimitErr = assertThrows(IllegalStateException.class, () ->
                client.complete(List.of(ChatMessage.user("hi")), List.of()));
        assertTrue(rateLimitErr.getMessage().contains("rate limit exceeded"));

        statusRef.set(500);
        IllegalStateException serverErr = assertThrows(IllegalStateException.class, () ->
                client.complete(List.of(ChatMessage.user("hi")), List.of()));
        assertFalse(serverErr.getMessage().contains(MOCK_API_KEY));
        assertTrue(serverErr.getMessage().contains("[REDACTED]"));
    }

    @Test
    void describesNetworkErrorsWithoutLeakingTokens() {
        assertTrue(FailureMessage.describe(new ConnectException("refused")).contains("无法连接服务"));
        assertTrue(FailureMessage.describe(new HttpTimeoutException("timed out")).contains("请求超时"));
        assertTrue(FailureMessage.describe(new UnknownHostException("api.x.ai")).contains("无法解析"));
        String redacted = FailureMessage.describe(new RuntimeException("failed with Bearer " + MOCK_API_KEY));
        assertFalse(redacted.contains(MOCK_API_KEY));
        assertTrue(redacted.contains("Bearer [REDACTED]"));
    }

    @Test
    void enforcesVisionCapabilityFlagForXai(@TempDir Path tempDir) throws Exception {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        AtomicReference<String> requestBody = new AtomicReference<>();
        server.createContext("/v1/chat/completions", exchange -> {
            requestBody.set(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] bytes = "{\"choices\":[{\"message\":{\"role\":\"assistant\",\"content\":\"saw image\"},\"finish_reason\":\"stop\"}]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        AttachmentService attachments = new AttachmentService(tempDir, mapper);
        ChatAttachment image = attachments.save(UUID.randomUUID().toString(), "dot.png", "image/png",
                new byte[]{(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A});

        String baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
        ModelRegistry registry = newRegistry();
        ModelRouter router = new ModelRouter(registry, mapper);
        router.setAttachmentService(attachments);

        ModelProfile noVision = registry.create("Grok No Vision", "xai", baseUrl, "grok-4.7",
                MOCK_API_KEY, "", 0, true, false, true, true, false, 128000,
                null, null, null, null, null, 30, null, null, "disabled", null, null);
        ModelProfile withVision = registry.create("Grok Vision", "xai", baseUrl, "grok-vision-mock",
                MOCK_API_KEY, "", 0, true, false, true, true, true, 128000,
                null, null, null, null, null, 30, null, null, "disabled", null, null);

        ChatMessage imageMessage = ChatMessage.user("describe", List.of(image));
        assertThrows(ModelConfigurationException.class, () ->
                router.complete(List.of(imageMessage), List.of(), null, noVision.id()));

        ModelResponse response = router.complete(List.of(imageMessage), List.of(), null, withVision.id());
        assertEquals("saw image", response.content());
        assertNotNull(requestBody.get());
        assertTrue(requestBody.get().contains("image_url"));
    }

    private ModelRegistry newRegistry() {
        return new ModelRegistry(new InMemoryModelProfileStore(),
                "https://api.deepseek.com", "deepseek", "deepseek-v4-flash", "mock-deepseek", "", 0);
    }
}
