package io.github.git13166956007.aster.webhook;

import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

public record WebhookSubscription(
        String id, String tenantId, String url, String secret,
        String eventFilter, String channel, boolean enabled, int maxRetries,
        Instant createdAt, Instant updatedAt) {

    public WebhookSubscription(String id, String tenantId, String url, String secret,
                               String eventFilter, boolean enabled, int maxRetries,
                               Instant createdAt, Instant updatedAt) {
        this(id, tenantId, url, secret, eventFilter, "generic", enabled, maxRetries, createdAt, updatedAt);
    }

    public WebhookSubscription {
        if (id == null || id.isBlank()) id = UUID.randomUUID().toString();
        if (tenantId == null || tenantId.isBlank()) tenantId = "default";
        if (url == null || (!url.startsWith("https://") && !url.startsWith("http://")))
            throw new IllegalArgumentException("webhook URL must use http(s)");
        if (eventFilter == null || eventFilter.isBlank()) eventFilter = "*";
        channel = (channel == null || channel.isBlank()) ? "generic" : channel.trim().toLowerCase(Locale.ROOT);
        if (maxRetries < 0) maxRetries = 3;
        if (maxRetries > 10) maxRetries = 10;
        createdAt = createdAt == null ? Instant.now() : createdAt;
        updatedAt = updatedAt == null ? Instant.now() : updatedAt;
    }
}
