package io.github.git13166956007.aster.webhook;

import io.github.git13166956007.aster.observability.StructuredLogger;
import io.github.git13166956007.aster.security.TenantContext;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import tools.jackson.databind.ObjectMapper;

public final class WebhookDispatcher implements AutoCloseable {
    private static final StructuredLogger log = StructuredLogger.of(WebhookDispatcher.class);
    private final WebhookStore store;
    private final boolean allowPrivateEndpoints;
    private final HttpClient http;
    private final ObjectMapper mapper;
    private final ScheduledExecutorService retryScheduler;

    public WebhookDispatcher() {
        this(new InMemoryWebhookStore(), false);
    }

    public WebhookDispatcher(WebhookStore store, boolean allowPrivateEndpoints) {
        this.store = store == null ? new InMemoryWebhookStore() : store;
        this.allowPrivateEndpoints = allowPrivateEndpoints;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.mapper = new ObjectMapper();
        this.retryScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "webhook-retry");
            t.setDaemon(true);
            return t;
        });
    }

    public WebhookSubscription subscribe(WebhookSubscription sub) {
        if (!isAllowedUrl(sub.url())) {
            throw new IllegalArgumentException("webhook URL targets a disallowed or private address");
        }
        WebhookSubscription scoped = new WebhookSubscription(
                sub.id(), TenantContext.get(), sub.url(), sub.secret(), sub.eventFilter(),
                sub.channel(), sub.enabled(), sub.maxRetries(), sub.createdAt(), Instant.now());
        store.save(scoped);
        return scoped;
    }

    public boolean unsubscribe(String id) {
        return store.delete(TenantContext.get(), id);
    }

    public Optional<WebhookSubscription> find(String id) {
        return store.find(TenantContext.get(), id);
    }

    public List<WebhookSubscription> list() {
        return store.list(TenantContext.get());
    }

    public void dispatch(String eventType, Map<String, Object> payload) {
        dispatchForTenant(TenantContext.get(), eventType, payload);
    }

    public void dispatchForTenant(String tenantId, String eventType, Map<String, Object> payload) {
        for (WebhookSubscription sub : store.list(tenantId)) {
            if (!sub.enabled()) continue;
            if (sub.eventFilter() != null && !"*".equals(sub.eventFilter())
                    && !sub.eventFilter().equals(eventType)) continue;
            deliver(sub, eventType, payload, 0);
        }
    }

    public void test(String id) {
        WebhookSubscription sub = store.find(TenantContext.get(), id)
                .orElseThrow(() -> new IllegalArgumentException("unknown webhook: " + id));
        deliver(sub, "webhook.test", Map.of("message", "Aster Studio webhook test notification"), 0);
    }

    public Map<String, Object> formatPayload(String channel, String eventType, Map<String, Object> payload) {
        String ch = channel == null ? "generic" : channel.toLowerCase(Locale.ROOT);
        String summary = "[Aster Studio] " + eventType + "\n" + (payload == null ? "" : payload.toString());
        return switch (ch) {
            case "feishu" -> Map.of("msg_type", "text", "content", Map.of("text", summary));
            case "wecom" -> Map.of("msgtype", "markdown", "markdown", Map.of("content", "**Aster Studio** `" + eventType + "`\n" + payload));
            case "dingtalk" -> Map.of("msgtype", "markdown", "markdown", Map.of("title", "Aster Studio: " + eventType, "text", "### Aster Studio\n- Event: `" + eventType + "`\n- Data: `" + payload + "`"));
            case "slack" -> Map.of("text", summary);
            default -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("event", eventType);
                body.put("timestamp", Instant.now().toString());
                body.put("data", payload == null ? Map.of() : payload);
                yield body;
            }
        };
    }

    boolean isAllowedUrl(String url) {
        if (url == null || url.isBlank()) return false;
        try {
            URI uri = URI.create(url.trim());
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null) return false;
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return false;
            if (allowPrivateEndpoints) return true;
            if (!"https".equalsIgnoreCase(scheme)) return false;
            InetAddress address = InetAddress.getByName(uri.getHost());
            return !(address.isAnyLocalAddress()
                    || address.isLoopbackAddress()
                    || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress());
        } catch (Exception e) {
            return false;
        }
    }

    private void deliver(WebhookSubscription sub, String eventType, Map<String, Object> payload, int attempt) {
        if (!isAllowedUrl(sub.url())) {
            log.warn("Webhook blocked by SSRF policy", Map.of("url", sub.url(), "event", eventType));
            return;
        }
        try {
            String json = mapper.writeValueAsString(formatPayload(sub.channel(), eventType, payload));
            HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(sub.url()))
                    .POST(HttpRequest.BodyPublishers.ofString(json, StandardCharsets.UTF_8))
                    .header("Content-Type", "application/json")
                    .header("X-ASTER-Event", eventType)
                    .timeout(Duration.ofSeconds(10));

            if (sub.secret() != null && !sub.secret().isBlank()) {
                builder.header("X-ASTER-Signature", "sha256=" + hmacSha256(sub.secret(), json));
            }

            http.sendAsync(builder.build(), HttpResponse.BodyHandlers.discarding())
                    .thenAccept(response -> {
                        if (response.statusCode() >= 400 && attempt < sub.maxRetries()) {
                            retryScheduler.schedule(
                                    () -> deliver(sub, eventType, payload, attempt + 1),
                                    (long) Math.pow(2, attempt), TimeUnit.SECONDS);
                        } else if (response.statusCode() >= 400) {
                            log.warn("Webhook delivery failed", Map.of(
                                    "url", sub.url(), "event", eventType,
                                    "status", String.valueOf(response.statusCode()),
                                    "attempt", String.valueOf(attempt)));
                        }
                    });
        } catch (Exception e) {
            log.error("Webhook dispatch error", e);
        }
    }

    private static String hmacSha256(String secret, String payload) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            byte[] hash = mac.doFinal(payload.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder();
            for (byte b : hash) hex.append(String.format("%02x", b));
            return hex.toString();
        } catch (Exception e) {
            return "";
        }
    }

    @Override
    public void close() { retryScheduler.shutdownNow(); }
}
