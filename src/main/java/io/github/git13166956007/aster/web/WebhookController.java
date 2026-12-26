package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.security.TenantContext;
import io.github.git13166956007.aster.webhook.WebhookDispatcher;
import io.github.git13166956007.aster.webhook.WebhookSubscription;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/webhooks")
public final class WebhookController {
    private final WebhookDispatcher dispatcher;

    public WebhookController(WebhookDispatcher dispatcher) {
        this.dispatcher = dispatcher;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return dispatcher.list().stream().map(WebhookController::sanitize).toList();
    }

    @PostMapping
    public Map<String, Object> create(@RequestBody WebhookRequest req) {
        if (req == null || req.url() == null || req.url().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "webhook url is required");
        }
        try {
            WebhookSubscription sub = new WebhookSubscription(
                    null,
                    TenantContext.get(),
                    req.url().trim(),
                    req.secret(),
                    req.eventFilter(),
                    req.channel(),
                    req.enabled() == null || req.enabled(),
                    req.maxRetries() == null ? 3 : req.maxRetries(),
                    Instant.now(),
                    Instant.now());
            return sanitize(dispatcher.subscribe(sub));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        if (!dispatcher.unsubscribe(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown webhook: " + id);
        }
    }

    @PostMapping("/{id}/test")
    public Map<String, Object> test(@PathVariable String id) {
        try {
            dispatcher.test(id);
            return Map.of("sent", true, "id", id);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
    }

    private static Map<String, Object> sanitize(WebhookSubscription sub) {
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", sub.id());
        view.put("url", sub.url());
        view.put("eventFilter", sub.eventFilter());
        view.put("channel", sub.channel());
        view.put("enabled", sub.enabled());
        view.put("maxRetries", sub.maxRetries());
        view.put("secretConfigured", sub.secret() != null && !sub.secret().isBlank());
        view.put("createdAt", sub.createdAt());
        view.put("updatedAt", sub.updatedAt());
        return view;
    }

    public record WebhookRequest(String url, String secret, String eventFilter,
                                 String channel, Boolean enabled, Integer maxRetries) {}
}
