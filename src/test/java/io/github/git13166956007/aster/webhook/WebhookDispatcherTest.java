package io.github.git13166956007.aster.webhook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.git13166956007.aster.security.TenantContext;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class WebhookDispatcherTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void rejectsPrivateAndHttpUrlsByDefault() {
        try (WebhookDispatcher dispatcher = new WebhookDispatcher(new InMemoryWebhookStore(), false)) {
            assertThatThrownBy(() -> dispatcher.subscribe(new WebhookSubscription(
                    null, "default", "https://127.0.0.1/hook", null, "*", "generic", true, 3,
                    Instant.now(), Instant.now())))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> dispatcher.subscribe(new WebhookSubscription(
                    null, "default", "http://example.com/hook", null, "*", "generic", true, 3,
                    Instant.now(), Instant.now())))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Test
    void formatsImChannelPayloadsAndIsolatesTenants() {
        try (WebhookDispatcher dispatcher = new WebhookDispatcher(new InMemoryWebhookStore(), true)) {
            TenantContext.set("tenant-a");
            WebhookSubscription sub = dispatcher.subscribe(new WebhookSubscription(
                    null, "tenant-a", "http://127.0.0.1:9999/hook", "sec", "*", "feishu", true, 3,
                    Instant.now(), Instant.now()));
            assertThat(dispatcher.list()).hasSize(1);

            TenantContext.set("tenant-b");
            assertThat(dispatcher.list()).isEmpty();
            assertThat(dispatcher.unsubscribe(sub.id())).isFalse();

            Map<String, Object> feishu = dispatcher.formatPayload("feishu", "run.done", Map.of("id", "r1"));
            assertThat(feishu).containsEntry("msg_type", "text");

            Map<String, Object> wecom = dispatcher.formatPayload("wecom", "run.done", Map.of("id", "r1"));
            assertThat(wecom).containsEntry("msgtype", "markdown");

            Map<String, Object> dingtalk = dispatcher.formatPayload("dingtalk", "run.done", Map.of("id", "r1"));
            assertThat(dingtalk).containsEntry("msgtype", "markdown");

            Map<String, Object> slack = dispatcher.formatPayload("slack", "run.done", Map.of("id", "r1"));
            assertThat(slack).containsKey("text");
        }
    }
}
