package io.github.git13166956007.aster.hook;

import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Evaluates tenant-scoped lifecycle hooks on tool execution, approvals, and run completion. */
public final class HookEngine {
    private final HookStore store;
    private final AuditLogger auditLogger;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build();
    private final boolean allowPrivateWebhooks;

    public HookEngine(HookStore store, AuditLogger auditLogger) {
        this(store, auditLogger, false);
    }

    public HookEngine(HookStore store, AuditLogger auditLogger, boolean allowPrivateWebhooks) {
        this.store = store == null ? new InMemoryHookStore() : store;
        this.auditLogger = auditLogger;
        this.allowPrivateWebhooks = allowPrivateWebhooks;
    }

    public HookRule save(HookRule rule) {
        HookRule normalized = new HookRule(rule.id(), rule.name(), rule.event(), rule.toolPattern(),
                rule.argumentPattern(), rule.action(), rule.targetUrl(), rule.message(), rule.enabled(),
                rule.createdAt(), Instant.now());
        store.save(TenantContext.get(), normalized);
        return normalized;
    }

    public Optional<HookRule> find(String id) {
        return store.find(TenantContext.get(), id);
    }

    public List<HookRule> list() {
        return store.list(TenantContext.get());
    }

    public boolean delete(String id) {
        return store.delete(TenantContext.get(), id);
    }

    public HookDecision evaluate(HookEvent event, String toolName, JsonNode arguments) {
        return evaluate(event, toolName, arguments, false);
    }

    public HookDecision evaluate(HookEvent event, String toolName, JsonNode arguments, boolean dryRun) {
        String tenantId = TenantContext.get();
        String serializedArgs = arguments == null ? "" : arguments.toString();
        List<String> matchedIds = new ArrayList<>();
        String blockReason = null;

        for (HookRule rule : store.list(tenantId)) {
            if (!rule.enabled() || rule.event() != event) continue;
            if (!matchesGlob(rule.toolPattern(), toolName == null ? "" : toolName)) continue;
            if (!matchesArgument(rule.argumentPattern(), serializedArgs)) continue;

            matchedIds.add(rule.id());
            if (!dryRun) {
                if (rule.action() == HookAction.AUDIT_LOG && auditLogger != null) {
                    auditLogger.logAllowed(SecurityContext.get(), "HOOK_" + event.name(),
                            "hook", rule.id(), "tool=" + toolName + (rule.message() == null ? "" : ",msg=" + rule.message()));
                } else if (rule.action() == HookAction.WEBHOOK && rule.targetUrl() != null && !rule.targetUrl().isBlank()) {
                    dispatchWebhookAsync(rule, event, toolName, serializedArgs);
                }
            }
            if (rule.action() == HookAction.BLOCK && blockReason == null) {
                blockReason = rule.message() != null && !rule.message().isBlank()
                        ? rule.message() : "blocked by hook rule: " + rule.name();
                if (!dryRun && auditLogger != null) {
                    auditLogger.logDenied(SecurityContext.get(), "HOOK_BLOCK_" + event.name(),
                            "tool", toolName, blockReason);
                }
            }
        }
        return blockReason != null ? HookDecision.block(blockReason, matchedIds) : HookDecision.allow(matchedIds);
    }

    private void dispatchWebhookAsync(HookRule rule, HookEvent event, String toolName, String args) {
        try {
            URI uri = URI.create(rule.targetUrl().trim());
            if (!isAllowedOutbound(uri)) return;
            String payload = mapper.writeValueAsString(java.util.Map.of(
                    "hookId", rule.id(),
                    "hookName", rule.name(),
                    "event", event.name(),
                    "toolName", toolName == null ? "" : toolName,
                    "arguments", args.length() > 1000 ? args.substring(0, 1000) : args,
                    "timestamp", Instant.now().toString()));
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(5))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(payload, StandardCharsets.UTF_8))
                    .build();
            httpClient.sendAsync(request, HttpResponse.BodyHandlers.discarding());
        } catch (Exception ignored) {
            // Hook webhooks are best-effort and must not break tool execution.
        }
    }

    private boolean isAllowedOutbound(URI uri) {
        if (uri == null || uri.getHost() == null || uri.getScheme() == null) return false;
        String scheme = uri.getScheme().toLowerCase(Locale.ROOT);
        if (!"https".equals(scheme) && !"http".equals(scheme)) return false;
        if (allowPrivateWebhooks) return true;
        try {
            InetAddress address = InetAddress.getByName(uri.getHost());
            return !(address.isAnyLocalAddress()
                    || address.isLoopbackAddress()
                    || address.isLinkLocalAddress()
                    || address.isSiteLocalAddress());
        } catch (Exception e) {
            return false;
        }
    }

    static boolean matchesGlob(String pattern, String value) {
        if (pattern == null || pattern.isBlank() || "*".equals(pattern.trim())) return true;
        String regex = "^" + Pattern.quote(pattern.trim()).replace("*", "\\E.*\\Q").replace("?", "\\E.\\Q") + "$";
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE).matcher(value).matches();
    }

    static boolean matchesArgument(String pattern, String serializedArgs) {
        if (pattern == null || pattern.isBlank()) return true;
        String needle = pattern.trim();
        String haystack = serializedArgs == null ? "" : serializedArgs;
        if (haystack.toLowerCase(Locale.ROOT).contains(needle.toLowerCase(Locale.ROOT))) {
            return true;
        }
        try {
            return Pattern.compile(needle, Pattern.CASE_INSENSITIVE).matcher(haystack).find();
        } catch (Exception ignored) {
            return false;
        }
    }
}
