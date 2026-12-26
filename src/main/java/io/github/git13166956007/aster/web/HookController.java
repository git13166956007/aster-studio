package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.hook.HookAction;
import io.github.git13166956007.aster.hook.HookDecision;
import io.github.git13166956007.aster.hook.HookEngine;
import io.github.git13166956007.aster.hook.HookEvent;
import io.github.git13166956007.aster.hook.HookRule;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping("/api/v1/hooks")
public final class HookController {
    private final HookEngine engine;

    public HookController(HookEngine engine) {
        this.engine = engine;
    }

    @GetMapping
    public List<HookRule> list() {
        return engine.list();
    }

    @PostMapping
    public HookRule create(@RequestBody HookRequest req) {
        if (req == null || req.name() == null || req.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "hook name is required");
        }
        try {
            HookRule rule = new HookRule(
                    null,
                    req.name().trim(),
                    HookEvent.valueOf(req.event().trim().toUpperCase()),
                    req.toolPattern(),
                    req.argumentPattern(),
                    HookAction.valueOf(req.action().trim().toUpperCase()),
                    req.targetUrl(),
                    req.message(),
                    req.enabled() == null || req.enabled(),
                    Instant.now(),
                    Instant.now());
            return engine.save(rule);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @PatchMapping("/{id}")
    public HookRule update(@PathVariable String id, @RequestBody HookRequest req) {
        HookRule existing = engine.find(id)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown hook: " + id));
        try {
            HookRule updated = new HookRule(
                    existing.id(),
                    req.name() == null || req.name().isBlank() ? existing.name() : req.name().trim(),
                    req.event() == null || req.event().isBlank() ? existing.event() : HookEvent.valueOf(req.event().trim().toUpperCase()),
                    req.toolPattern() == null ? existing.toolPattern() : req.toolPattern(),
                    req.argumentPattern() == null ? existing.argumentPattern() : req.argumentPattern(),
                    req.action() == null || req.action().isBlank() ? existing.action() : HookAction.valueOf(req.action().trim().toUpperCase()),
                    req.targetUrl() == null ? existing.targetUrl() : req.targetUrl(),
                    req.message() == null ? existing.message() : req.message(),
                    req.enabled() == null ? existing.enabled() : req.enabled(),
                    existing.createdAt(),
                    Instant.now());
            return engine.save(updated);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        if (!engine.delete(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown hook: " + id);
        }
    }

    @PostMapping("/test")
    public HookDecision dryRun(@RequestBody HookTestRequest req) {
        if (req == null || req.event() == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "event is required");
        }
        try {
            return engine.evaluate(HookEvent.valueOf(req.event().trim().toUpperCase()),
                    req.toolName(), req.arguments(), true);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    public record HookRequest(String name, String event, String toolPattern, String argumentPattern,
                              String action, String targetUrl, String message, Boolean enabled) {}

    public record HookTestRequest(String event, String toolName, JsonNode arguments) {}
}
