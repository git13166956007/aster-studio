package io.github.git13166956007.aster.provider.anthropic;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ChatModel;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.agent.ModelStreamListener;
import io.github.git13166956007.aster.agent.ToolCall;
import io.github.git13166956007.aster.provider.deepseek.ModelConfigurationException;
import io.github.git13166956007.aster.provider.deepseek.ModelQuotaException;
import io.github.git13166956007.aster.tool.ToolDefinition;
import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** Native Anthropic Messages API client supporting completion, SSE streaming, tool calling, and vision. */
public final class AnthropicChatModel implements ChatModel {
    private static final String DEFAULT_VERSION = "2023-06-01";
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final String apiKey;
    private final String model;
    private final URI endpoint;
    private final Double temperature;
    private final Double topP;
    private final Integer maxTokens;
    private final int timeoutSeconds;
    private final String requestOptionsJson;

    public AnthropicChatModel(ObjectMapper objectMapper, String baseUrl, String apiKey, String model,
                              String proxyHost, int proxyPort, Double temperature, Double topP,
                              Integer maxTokens, int timeoutSeconds, String requestOptionsJson) {
        this.objectMapper = objectMapper;
        this.apiKey = apiKey;
        this.model = model;
        this.temperature = temperature;
        this.topP = topP;
        this.maxTokens = maxTokens;
        this.timeoutSeconds = timeoutSeconds <= 0 ? 120 : timeoutSeconds;
        this.requestOptionsJson = requestOptionsJson;
        URI base = parseBaseEndpoint(baseUrl);
        this.endpoint = URI.create(base + "/messages");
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
        HttpResponse<String> response = httpClient.send(
                buildRequest(requestJson(messages, tools, false), key, false),
                HttpResponse.BodyHandlers.ofString());
        ensureSuccess(response.statusCode(), response.body(), key);
        return parseCompletion(objectMapper.readTree(response.body()));
    }

    @Override
    public ModelResponse stream(List<ChatMessage> messages, List<ToolDefinition> tools,
                                String requestApiKey, ModelStreamListener listener) throws Exception {
        String key = resolveApiKey(requestApiKey);
        HttpResponse<InputStream> response = httpClient.send(
                buildRequest(requestJson(messages, tools, true), key, true),
                HttpResponse.BodyHandlers.ofInputStream());
        if (response.statusCode() < 200 || response.statusCode() >= 300) {
            String body = new String(response.body().readAllBytes(), StandardCharsets.UTF_8);
            ensureSuccess(response.statusCode(), body, key);
        }

        StringBuilder content = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        Map<Integer, PartialToolCall> partialCalls = new LinkedHashMap<>();
        String stopReason = null;
        Integer promptTokens = null;
        Integer completionTokens = null;
        Integer cachedPromptTokens = null;
        String eventName = null;
        boolean sawSse = false;

        try (BufferedReader reader = new BufferedReader(new InputStreamReader(response.body(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                if (line.startsWith("event:")) {
                    eventName = line.substring(6).trim();
                } else if (line.startsWith("data:")) {
                    String data = line.substring(5).trim();
                    if (data.isEmpty() || "[DONE]".equals(data)) continue;
                    sawSse = true;
                    JsonNode node = objectMapper.readTree(data);
                    String type = node.path("type").asText(eventName == null ? "" : eventName);
                    switch (type) {
                        case "message_start" -> {
                            JsonNode usage = node.path("message").path("usage");
                            promptTokens = intVal(usage, "input_tokens", promptTokens);
                            cachedPromptTokens = intVal(usage, "cache_read_input_tokens", cachedPromptTokens);
                        }
                        case "content_block_start" -> {
                            JsonNode block = node.path("content_block");
                            if ("tool_use".equals(block.path("type").asText())) {
                                int idx = node.path("index").asInt(partialCalls.size());
                                PartialToolCall call = new PartialToolCall();
                                call.id = block.path("id").asText();
                                call.name = block.path("name").asText();
                                partialCalls.put(idx, call);
                            }
                        }
                        case "content_block_delta" -> {
                            JsonNode delta = node.path("delta");
                            String deltaType = delta.path("type").asText("");
                            if ("text_delta".equals(deltaType)) {
                                String text = delta.path("text").asText("");
                                if (!text.isEmpty()) {
                                    content.append(text);
                                    listener.onText(text);
                                }
                            } else if ("thinking_delta".equals(deltaType)) {
                                String thought = delta.path("thinking").asText("");
                                if (!thought.isEmpty()) {
                                    reasoning.append(thought);
                                    listener.onReasoning(thought);
                                }
                            } else if ("input_json_delta".equals(deltaType)) {
                                int idx = node.path("index").asInt(0);
                                PartialToolCall call = partialCalls.get(idx);
                                if (call != null) {
                                    call.arguments.append(delta.path("partial_json").asText(""));
                                }
                            }
                        }
                        case "message_delta" -> {
                            JsonNode delta = node.path("delta");
                            if (delta.hasNonNull("stop_reason")) {
                                stopReason = delta.path("stop_reason").asText(null);
                            }
                            JsonNode usage = node.path("usage");
                            completionTokens = intVal(usage, "output_tokens", completionTokens);
                        }
                        default -> { }
                    }
                }
            }
        }

        if (!sawSse) {
            throw new IllegalStateException("anthropic API returned 200 without an SSE payload");
        }

        List<ToolCall> calls = new ArrayList<>();
        for (PartialToolCall partial : partialCalls.values()) {
            String args = partial.arguments.length() == 0 ? "{}" : partial.arguments.toString();
            calls.add(new ToolCall(partial.id, partial.name, objectMapper.readTree(args)));
        }
        Integer total = promptTokens != null && completionTokens != null ? promptTokens + completionTokens : null;
        return new ModelResponse(
                content.length() == 0 ? null : content.toString(),
                calls,
                stopReason,
                promptTokens,
                completionTokens,
                total,
                reasoning.length() == 0 ? null : reasoning.toString(),
                cachedPromptTokens);
    }

    private ModelResponse parseCompletion(JsonNode root) throws Exception {
        StringBuilder text = new StringBuilder();
        StringBuilder reasoning = new StringBuilder();
        List<ToolCall> toolCalls = new ArrayList<>();
        JsonNode blocks = root.path("content");
        if (blocks.isArray()) {
            for (JsonNode block : blocks) {
                String type = block.path("type").asText("");
                if ("text".equals(type)) {
                    text.append(block.path("text").asText(""));
                } else if ("thinking".equals(type)) {
                    reasoning.append(block.path("thinking").asText(""));
                } else if ("tool_use".equals(type)) {
                    JsonNode input = block.path("input");
                    toolCalls.add(new ToolCall(
                            block.path("id").asText(),
                            block.path("name").asText(),
                            input.isMissingNode() || input.isNull() ? objectMapper.createObjectNode() : input));
                }
            }
        }
        JsonNode usage = root.path("usage");
        Integer promptTokens = intVal(usage, "input_tokens", null);
        Integer completionTokens = intVal(usage, "output_tokens", null);
        Integer total = promptTokens != null && completionTokens != null ? promptTokens + completionTokens : null;
        return new ModelResponse(
                text.length() == 0 ? null : text.toString(),
                toolCalls,
                root.path("stop_reason").asText(null),
                promptTokens,
                completionTokens,
                total,
                reasoning.length() == 0 ? null : reasoning.toString(),
                intVal(usage, "cache_read_input_tokens", null));
    }

    private ObjectNode requestJson(List<ChatMessage> messages, List<ToolDefinition> tools, boolean stream) {
        ObjectNode req = objectMapper.createObjectNode();
        if (requestOptionsJson != null && !requestOptionsJson.isBlank()) {
            try {
                JsonNode opts = objectMapper.readTree(requestOptionsJson);
                if (opts != null && opts.isObject()) {
                    opts.properties().forEach(e -> req.set(e.getKey(), e.getValue()));
                }
            } catch (Exception e) {
                throw new ModelConfigurationException("anthropic requestOptionsJson is invalid");
            }
        }
        req.put("model", model);
        req.put("max_tokens", maxTokens == null || maxTokens < 1 ? 4096 : maxTokens);
        req.put("stream", stream);
        if (temperature != null) req.put("temperature", temperature);
        if (topP != null) req.put("top_p", topP);

        StringBuilder system = new StringBuilder();
        ArrayNode msgArray = req.putArray("messages");
        for (ChatMessage message : ChatMessage.normalizeForModel(messages)) {
            if (message.role() == ChatMessage.Role.SYSTEM) {
                if (message.content() != null && !message.content().isBlank()) {
                    if (system.length() > 0) system.append("\n\n");
                    system.append(message.content());
                }
                continue;
            }
            if (message.role() == ChatMessage.Role.TOOL) {
                ObjectNode toolMsg = msgArray.addObject();
                toolMsg.put("role", "user");
                ArrayNode blocks = toolMsg.putArray("content");
                ObjectNode result = blocks.addObject();
                result.put("type", "tool_result");
                result.put("tool_use_id", message.toolCallId());
                result.put("content", message.content() == null ? "" : message.content());
                continue;
            }
            ObjectNode item = msgArray.addObject();
            item.put("role", message.role() == ChatMessage.Role.ASSISTANT ? "assistant" : "user");
            ArrayNode blocks = item.putArray("content");
            if (message.content() != null && !message.content().isEmpty()) {
                ObjectNode textBlock = blocks.addObject();
                textBlock.put("type", "text");
                textBlock.put("text", message.content());
            }
            for (String dataUrl : message.imageDataUrls()) {
                String[] parsed = parseDataUrl(dataUrl);
                if (parsed == null) continue;
                ObjectNode img = blocks.addObject();
                img.put("type", "image");
                ObjectNode source = img.putObject("source");
                source.put("type", "base64");
                source.put("media_type", parsed[0]);
                source.put("data", parsed[1]);
            }
            for (ToolCall call : message.toolCalls()) {
                ObjectNode use = blocks.addObject();
                use.put("type", "tool_use");
                use.put("id", call.id());
                use.put("name", call.name());
                use.set("input", call.arguments() == null ? objectMapper.createObjectNode() : call.arguments().deepCopy());
            }
        }
        if (system.length() > 0) req.put("system", system.toString());

        if (!tools.isEmpty()) {
            ArrayNode toolArr = req.putArray("tools");
            for (ToolDefinition def : tools) {
                ObjectNode t = toolArr.addObject();
                t.put("name", def.name());
                t.put("description", def.description());
                t.set("input_schema", def.parameters().deepCopy());
            }
        }
        return req;
    }

    private HttpRequest buildRequest(ObjectNode body, String key, boolean streaming) throws Exception {
        return HttpRequest.newBuilder(endpoint)
                .timeout(Duration.ofSeconds(timeoutSeconds))
                .header("x-api-key", key)
                .header("anthropic-version", DEFAULT_VERSION)
                .header("Content-Type", "application/json")
                .header("Accept", streaming ? "text/event-stream" : "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(objectMapper.writeValueAsString(body)))
                .build();
    }

    private String resolveApiKey(String requestApiKey) {
        String effective = requestApiKey == null || requestApiKey.isBlank() ? apiKey : requestApiKey.trim();
        if (effective == null || effective.isBlank()) {
            throw new ModelConfigurationException("anthropic API key is not configured");
        }
        return effective;
    }

    private static URI parseBaseEndpoint(String baseUrl) {
        String candidate = baseUrl == null || baseUrl.isBlank() ? "https://api.anthropic.com/v1" : baseUrl.trim();
        if (candidate.endsWith("/")) candidate = candidate.substring(0, candidate.length() - 1);
        try {
            URI uri = URI.create(candidate);
            if (!uri.isAbsolute() || uri.getHost() == null || uri.getScheme() == null
                    || (!"http".equalsIgnoreCase(uri.getScheme()) && !"https".equalsIgnoreCase(uri.getScheme()))) {
                throw new ModelConfigurationException("anthropic baseUrl is invalid: please configure a valid http(s) URL");
            }
            return uri;
        } catch (IllegalArgumentException e) {
            throw new ModelConfigurationException("anthropic baseUrl is invalid: please configure a valid http(s) URL");
        }
    }

    private static void ensureSuccess(int statusCode, String body, String apiKey) {
        if (statusCode >= 200 && statusCode < 300) return;
        if (statusCode == 402) {
            throw new ModelQuotaException("anthropic API 余额不足，请检查账单状态。");
        }
        if (statusCode == 401 || statusCode == 403) {
            throw new ModelConfigurationException("anthropic API returned " + statusCode
                    + ": authentication failed, please check your API key.");
        }
        if (statusCode == 404) {
            throw new ModelConfigurationException("anthropic API returned 404: model or endpoint not found.");
        }
        if (statusCode == 429) {
            throw new IllegalStateException("anthropic API returned 429: rate limit exceeded, please retry later.");
        }
        String safe = body == null ? "" : body.replace(apiKey, "[REDACTED]");
        if (safe.length() > 1000) safe = safe.substring(0, 1000) + "...";
        throw new IllegalStateException("anthropic API returned " + statusCode + ": " + safe);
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

    private static final class PartialToolCall {
        String id;
        String name;
        final StringBuilder arguments = new StringBuilder();
    }
}
