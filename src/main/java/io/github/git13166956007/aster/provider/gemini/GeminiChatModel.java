package io.github.git13166956007.aster.provider.gemini;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ChatModel;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.agent.ModelStreamListener;
import io.github.git13166956007.aster.agent.ToolCall;
import io.github.git13166956007.aster.provider.deepseek.ModelConfigurationException;
import io.github.git13166956007.aster.tool.ToolDefinition;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Native Google Gemini generateContent API client supporting completion, SSE streaming, tools, and vision. */
public final class GeminiChatModel implements ChatModel {
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;
    private final URI baseEndpoint;
    private final Double temperature;
    private final Double topP;
    private final Integer maxTokens;
    private final int timeoutSeconds;

    public GeminiChatModel(ObjectMapper objectMapper, String baseUrl, String apiKey, String model,
                           String proxyHost, int proxyPort, Double temperature, Double topP,
                           Integer maxTokens, int timeoutSeconds) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
        this.temperature = temperature;
        this.topP = topP;
        this.maxTokens = maxTokens;
        this.timeoutSeconds = timeoutSeconds <= 0 ? 120 : timeoutSeconds;
        this.baseEndpoint = parseBaseEndpoint(baseUrl);
        HttpClient.Builder client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15));
        if (proxyHost != null && !proxyHost.trim().isEmpty() && proxyPort > 0) {
            client.proxy(ProxySelector.of(new InetSocketAddress(proxyHost, proxyPort)));
        }
        this.httpClient = client.build();
    }

    @Override
    public ModelResponse complete(List<ChatMessage> messages, List<ToolDefinition> tools) throws Exception {
        return complete(messages, tools, null);
    }

    @Override
    public ModelResponse complete(List<ChatMessage> messages, List<ToolDefinition> tools,
                                  String requestApiKey) throws Exception {
        String key = resolveApiKey(requestApiKey);
        String encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8);
        URI uri = URI.create(baseEndpoint + "/models/" + encodedModel + ":generateContent");
        HttpResponse<String> response = httpClient.send(
                buildRequest(uri, requestJson(messages, tools), key, false),
                HttpResponse.BodyHandlers.ofString());
        ensureSuccess(response.statusCode(), response.body(), key);
        return parseResponse(objectMapper.readTree(response.body()));
    }

    @Override
    public ModelResponse stream(List<ChatMessage> messages, List<ToolDefinition> tools,
                                String requestApiKey, ModelStreamListener listener) throws Exception {
        String key = resolveApiKey(requestApiKey);
        String encodedModel = URLEncoder.encode(model, StandardCharsets.UTF_8);
        URI uri = URI.create(baseEndpoint + "/models/" + encodedModel + ":streamGenerateContent?alt=sse");
        HttpResponse<InputStream> response = httpClient.send(
                buildRequest(uri, requestJson(messages, tools), key, true),
                HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String body = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
            ensureSuccess(response.statusCode(), body, key);
        }

        StringBuilder content = new StringBuilder();
        List<ToolCall> toolCalls = new ArrayList<>();
        String finishReason = null;
        Integer promptTokens = null;
        Integer completionTokens = null;
        Integer totalTokens = null;
        Integer cachedPromptTokens = null;
        boolean sawSse = false;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.isEmpty() || "[DONE]".equals(data)) continue;
                sawSse = true;
                JsonNode chunk = objectMapper.readTree(data);
                JsonNode candidate = chunk.path("candidates").path(0);
                if (candidate.hasNonNull("finishReason")) {
                    finishReason = candidate.path("finishReason").asText(null);
                }
                JsonNode parts = candidate.path("content").path("parts");
                if (parts.isArray()) {
                    for (JsonNode part : parts) {
                        if (part.hasNonNull("text")) {
                            String delta = part.path("text").asText("");
                            if (!delta.isEmpty()) {
                                content.append(delta);
                                listener.onText(delta);
                            }
                        } else if (part.has("functionCall")) {
                            JsonNode fc = part.path("functionCall");
                            toolCalls.add(new ToolCall(
                                    UUID.randomUUID().toString(),
                                    fc.path("name").asText(),
                                    fc.has("args") ? fc.path("args") : objectMapper.createObjectNode()));
                        }
                    }
                }
                JsonNode usage = chunk.path("usageMetadata");
                if (usage.isObject()) {
                    promptTokens = intVal(usage, "promptTokenCount", promptTokens);
                    completionTokens = intVal(usage, "candidatesTokenCount", completionTokens);
                    totalTokens = intVal(usage, "totalTokenCount", totalTokens);
                    cachedPromptTokens = intVal(usage, "cachedContentTokenCount", cachedPromptTokens);
                }
            }
        }

        if (!sawSse) {
            throw new IllegalStateException("gemini API returned 200 without an SSE payload");
        }
        return new ModelResponse(
                content.length() == 0 ? null : content.toString(),
                toolCalls,
                finishReason,
                promptTokens,
                completionTokens,
                totalTokens,
                null,
                cachedPromptTokens);
    }

    private ModelResponse parseResponse(JsonNode root) {
        JsonNode candidate = root.path("candidates").path(0);
        StringBuilder text = new StringBuilder();
        List<ToolCall> toolCalls = new ArrayList<>();
        JsonNode parts = candidate.path("content").path("parts");
        if (parts.isArray()) {
            for (JsonNode part : parts) {
                if (part.hasNonNull("text")) {
                    text.append(part.path("text").asText(""));
                } else if (part.has("functionCall")) {
                    JsonNode fc = part.path("functionCall");
                    toolCalls.add(new ToolCall(
                            UUID.randomUUID().toString(),
                            fc.path("name").asText(),
                            fc.has("args") ? fc.path("args") : objectMapper.createObjectNode()));
                }
            }
        }
        JsonNode usage = root.path("usageMetadata");
        return new ModelResponse(
                text.length() == 0 ? null : text.toString(),
                toolCalls,
                candidate.path("finishReason").asText(null),
                intVal(usage, "promptTokenCount", null),
                intVal(usage, "candidatesTokenCount", null),
                intVal(usage, "totalTokenCount", null),
                null,
                intVal(usage, "cachedContentTokenCount", null));
    }

    private ObjectNode requestJson(List<ChatMessage> messages, List<ToolDefinition> tools) {
        ObjectNode req = objectMapper.createObjectNode();
        StringBuilder system = new StringBuilder();
        ArrayNode contents = req.putArray("contents");
        Map<String, String> toolCallNames = new HashMap<>();

        for (ChatMessage message : ChatMessage.normalizeForModel(messages)) {
            if (message.role() == ChatMessage.Role.SYSTEM) {
                if (message.content() != null && !message.content().isBlank()) {
                    if (system.length() > 0) system.append("\n\n");
                    system.append(message.content());
                }
                continue;
            }
            ObjectNode entry = contents.addObject();
            if (message.role() == ChatMessage.Role.ASSISTANT) {
                entry.put("role", "model");
                ArrayNode parts = entry.putArray("parts");
                if (message.content() != null && !message.content().isEmpty()) {
                    parts.addObject().put("text", message.content());
                }
                for (ToolCall call : message.toolCalls()) {
                    toolCallNames.put(call.id(), call.name());
                    ObjectNode fc = parts.addObject().putObject("functionCall");
                    fc.put("name", call.name());
                    fc.set("args", call.arguments() == null ? objectMapper.createObjectNode() : call.arguments().deepCopy());
                }
            } else if (message.role() == ChatMessage.Role.TOOL) {
                entry.put("role", "user");
                ArrayNode parts = entry.putArray("parts");
                ObjectNode fr = parts.addObject().putObject("functionResponse");
                fr.put("name", toolCallNames.getOrDefault(message.toolCallId(), "tool"));
                ObjectNode responseObj = fr.putObject("response");
                responseObj.put("result", message.content() == null ? "" : message.content());
            } else {
                entry.put("role", "user");
                ArrayNode parts = entry.putArray("parts");
                if (message.content() != null && !message.content().isEmpty()) {
                    parts.addObject().put("text", message.content());
                }
                for (String dataUrl : message.imageDataUrls()) {
                    String[] parsed = parseDataUrl(dataUrl);
                    if (parsed == null) continue;
                    ObjectNode inline = parts.addObject().putObject("inlineData");
                    inline.put("mimeType", parsed[0]);
                    inline.put("data", parsed[1]);
                }
            }
        }
        if (system.length() > 0) {
            req.putObject("systemInstruction").putArray("parts").addObject().put("text", system.toString());
        }
        if (temperature != null || topP != null || maxTokens != null) {
            ObjectNode gen = req.putObject("generationConfig");
            if (temperature != null) gen.put("temperature", temperature);
            if (topP != null) gen.put("topP", topP);
            if (maxTokens != null) gen.put("maxOutputTokens", maxTokens);
        }
        if (!tools.isEmpty()) {
            ArrayNode decls = req.putArray("tools").addObject().putArray("functionDeclarations");
            for (ToolDefinition def : tools) {
                ObjectNode d = decls.addObject();
                d.put("name", def.name());
                d.put("description", def.description());
                d.set("parameters", def.parameters().deepCopy());
            }
        }
        return req;
    }

    private HttpRequest buildRequest(URI uri, ObjectNode body, String key, boolean streaming) throws Exception {
        return HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("x-goog-api-key", key)
                .header("Content-Type", "application/json")
                .header("Accept", streaming ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
    }

    private String resolveApiKey(String requestApiKey) {
        String effective = requestApiKey == null || requestApiKey.isBlank() ? apiKey : requestApiKey.trim();
        if (effective == null || effective.isBlank()) {
            throw new ModelConfigurationException("gemini API key is not configured");
        }
        return effective;
    }

    private static URI parseBaseEndpoint(String baseUrl) {
        String candidate = baseUrl == null || baseUrl.isBlank()
                ? "https://generativelanguage.googleapis.com/v1beta" : baseUrl.trim();
        if (candidate.endsWith("/")) candidate = candidate.substring(0, candidate.length() - 1);
        try {
            URI uri = URI.create(candidate);
            if (!uri.isAbsolute() || uri.getHost() == null || uri.getScheme() == null
                    || (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))) {
                throw new ModelConfigurationException("gemini baseUrl is invalid: please configure a valid http(s) URL");
            }
            return uri;
        } catch (IllegalArgumentException e) {
            throw new ModelConfigurationException("gemini baseUrl is invalid: please configure a valid http(s) URL");
        }
    }

    private static void ensureSuccess(int statusCode, String body, String apiKey) {
        if (statusCode >= 200 && statusCode < 300) return;
        if (statusCode == 401 || statusCode == 403) {
            throw new ModelConfigurationException("gemini API returned " + statusCode
                    + ": authentication failed, please check your API key.");
        }
        if (statusCode == 404) {
            throw new ModelConfigurationException("gemini API returned 404: model or endpoint not found.");
        }
        if (statusCode == 429) {
            throw new IllegalStateException("gemini API returned 429: rate limit exceeded, please retry later.");
        }
        String safe = body == null ? "" : body.replace(apiKey, "[REDACTED]");
        if (safe.length() > 1000) safe = safe.substring(0, 1000) + "...";
        throw new IllegalStateException("gemini API returned " + statusCode + ": " + safe);
    }

    private static String[] parseDataUrl(String dataUrl) {
        if (dataUrl == null || !dataUrl.startsWith("data:")) return null;
        int comma = dataUrl.indexOf(',');
        if (comma < 0) return null;
        String meta = dataUrl.substring(5, comma);
        int semi = meta.indexOf(';');
        String mime = semi >= 0 ? meta.substring(0, semi) : meta;
        return new String[]{mime, dataUrl.substring(comma + 1)};
    }

    private static Integer intVal(JsonNode node, String field, Integer fallback) {
        if (node == null || !node.isObject() || !node.has(field) || node.path(field).isNull()) return fallback;
        return node.path(field).isIntegralNumber() ? node.path(field).asInt() : fallback;
    }
}
