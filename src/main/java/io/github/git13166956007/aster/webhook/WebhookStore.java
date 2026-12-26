package io.github.git13166956007.aster.webhook;

import java.util.List;
import java.util.Optional;

public interface WebhookStore {
    void save(WebhookSubscription subscription);

    Optional<WebhookSubscription> find(String tenantId, String id);

    List<WebhookSubscription> list(String tenantId);

    boolean delete(String tenantId, String id);
}
