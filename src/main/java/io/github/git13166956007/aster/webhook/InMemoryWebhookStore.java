package io.github.git13166956007.aster.webhook;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryWebhookStore implements WebhookStore {
    private final Map<String, Map<String, WebhookSubscription>> byTenant = new ConcurrentHashMap<>();

    @Override
    public void save(WebhookSubscription subscription) {
        byTenant.computeIfAbsent(subscription.tenantId(), k -> new ConcurrentHashMap<>())
                .put(subscription.id(), subscription);
    }

    @Override
    public Optional<WebhookSubscription> find(String tenantId, String id) {
        Map<String, WebhookSubscription> map = byTenant.get(tenantId);
        return map == null ? Optional.empty() : Optional.ofNullable(map.get(id));
    }

    @Override
    public List<WebhookSubscription> list(String tenantId) {
        Map<String, WebhookSubscription> map = byTenant.get(tenantId);
        if (map == null) return List.of();
        return map.values().stream()
                .sorted(Comparator.comparing(WebhookSubscription::createdAt).reversed())
                .toList();
    }

    @Override
    public boolean delete(String tenantId, String id) {
        Map<String, WebhookSubscription> map = byTenant.get(tenantId);
        return map != null && map.remove(id) != null;
    }
}
