package io.github.git13166956007.aster.security;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import tools.jackson.databind.ObjectMapper;

/** Decorates an AuditLogger to asynchronously forward events to a SIEM webhook URL. */
public final class SiemAuditLogger implements AuditLogger, AutoCloseable {
    private final AuditLogger delegate;
    private final URI webhookUri;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final ExecutorService executor;

    public SiemAuditLogger(AuditLogger delegate, String webhookUrl, ObjectMapper objectMapper) {
        this.delegate = delegate;
        this.webhookUri = URI.create(webhookUrl.trim());
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
        this.executor = Executors.newSingleThreadExecutor(r -> {
            Thread t = new Thread(r, "aster-siem-forwarder");
            t.setDaemon(true);
            return t;
        });
    }

    @Override
    public void log(Principal principal, String action, String resourceType, String resourceId,
                    String outcome, String detail) {
        delegate.log(principal, action, resourceType, resourceId, outcome, detail);
        forward(principal, action, resourceType, resourceId, outcome, detail);
    }

    @Override
    public void logAllowed(Principal principal, String action, String resourceType, String resourceId, String detail) {
        delegate.logAllowed(principal, action, resourceType, resourceId, detail);
        forward(principal, action, resourceType, resourceId, "ALLOWED", detail);
    }

    @Override
    public void logDenied(Principal principal, String action, String resourceType, String resourceId, String detail) {
        delegate.logDenied(principal, action, resourceType, resourceId, detail);
        forward(principal, action, resourceType, resourceId, "DENIED", detail);
    }

    @Override
    public List<AuditEvent> recentForTenant(String tenantId) {
        return delegate.recentForTenant(tenantId);
    }

    private void forward(Principal principal, String action, String resourceType, String resourceId,
                         String outcome, String detail) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("timestamp", OffsetDateTime.now().toString());
        payload.put("tenantId", principal == null ? TenantContext.get() : principal.tenantId());
        payload.put("userId", principal == null ? "system" : principal.userId());
        payload.put("action", action);
        payload.put("resourceType", resourceType);
        payload.put("resourceId", resourceId);
        payload.put("outcome", outcome);
        payload.put("detail", detail);
        executor.submit(() -> {
            try {
                String json = objectMapper.writeValueAsString(payload);
                HttpRequest request = HttpRequest.newBuilder(webhookUri)
                        .timeout(Duration.ofSeconds(5))
                        .header("Content-Type", "application/json")
                        .POST(HttpRequest.BodyPublishers.ofString(json))
                        .build();
                httpClient.send(request, HttpResponse.BodyHandlers.discarding());
            } catch (Exception exception) {
                System.err.println("[aster] SIEM webhook delivery failed: " + exception.getMessage());
            }
        });
    }

    @Override
    public void close() {
        executor.shutdownNow();
    }
}
