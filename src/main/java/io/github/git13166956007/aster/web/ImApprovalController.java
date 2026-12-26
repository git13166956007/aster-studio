package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.agent.AgentLoop;
import io.github.git13166956007.aster.agent.AgentRunResult;
import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.SecurityContext;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/im/approval")
public final class ImApprovalController {
    private final AgentLoop agentLoop;
    private final AuditLogger auditLogger;
    private final String callbackSecret;

    public ImApprovalController(AgentLoop agentLoop,
                                AuditLogger auditLogger,
                                @Value("${aster.im.callback-secret:}") String callbackSecret) {
        this.agentLoop = agentLoop;
        this.auditLogger = auditLogger;
        this.callbackSecret = callbackSecret == null ? "" : callbackSecret.trim();
    }

    @PostMapping("/callback")
    public Map<String, Object> callback(
            @RequestBody(required = false) Map<String, Object> payload,
            @RequestHeader(value = "X-Aster-Callback-Token", required = false) String headerToken) {
        Map<String, Object> body = payload == null ? Map.of() : payload;

        // Verify optional callback secret first (constant-time).
        if (!callbackSecret.isEmpty()) {
            String supplied = headerToken != null && !headerToken.isBlank()
                    ? headerToken.trim()
                    : stringValue(body.get("token"));
            if (!matchesSecret(callbackSecret, supplied)) {
                auditLogger.logDenied(SecurityContext.get(), "IM_APPROVAL_CALLBACK", "run",
                        stringValue(body.get("runId")), "invalid callback token");
                throw new ResponseStatusException(HttpStatus.FORBIDDEN, "invalid callback token");
            }
        }

        // Feishu URL verification handshake.
        String challenge = stringValue(body.get("challenge"));
        if (challenge != null && !challenge.isEmpty()) {
            return Map.of("challenge", challenge);
        }

        Map<String, Object> actionValue = extractActionValue(body);
        String runId = firstNonBlank(stringValue(body.get("runId")), stringValue(actionValue.get("runId")));
        Boolean approved = firstNonNull(booleanValue(body.get("approved")), booleanValue(actionValue.get("approved")));
        String scope = firstNonBlank(stringValue(body.get("scope")), stringValue(actionValue.get("scope")));
        if (scope == null) {
            scope = "once";
        }

        if (runId == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "missing runId");
        }
        if (approved == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "missing approved boolean");
        }

        try {
            AgentRunResult result = agentLoop.resumeApproval(runId, approved, null);
            auditLogger.logAllowed(SecurityContext.get(), "IM_APPROVAL_CALLBACK", "run", runId,
                    "approved=" + approved + ",scope=" + scope);
            Map<String, Object> response = new LinkedHashMap<>();
            response.put("status", "ok");
            response.put("runId", runId);
            response.put("approved", approved);
            response.put("scope", scope);
            response.put("runStatus", result != null && result.pendingApproval() != null
                    ? "WAITING_APPROVAL" : "COMPLETED");
            return response;
        } catch (IllegalArgumentException | IllegalStateException e) {
            auditLogger.logDenied(SecurityContext.get(), "IM_APPROVAL_CALLBACK", "run", runId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        } catch (Exception e) {
            auditLogger.logDenied(SecurityContext.get(), "IM_APPROVAL_CALLBACK", "run", runId, e.getMessage());
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "failed to resume approval", e);
        }
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> extractActionValue(Map<String, Object> body) {
        Object action = body.get("action");
        if (action instanceof Map<?, ?> actionMap) {
            Object value = actionMap.get("value");
            if (value instanceof Map<?, ?> valueMap) {
                return (Map<String, Object>) valueMap;
            }
        }
        return Map.of();
    }

    private static boolean matchesSecret(String expected, String supplied) {
        if (supplied == null || supplied.isEmpty()) return false;
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                supplied.getBytes(StandardCharsets.UTF_8));
    }

    private static String stringValue(Object raw) {
        if (raw == null) return null;
        String value = raw.toString().trim();
        return value.isEmpty() ? null : value;
    }

    private static Boolean booleanValue(Object raw) {
        if (raw == null) return null;
        if (raw instanceof Boolean b) return b;
        if (raw instanceof String s) {
            if ("true".equalsIgnoreCase(s.trim())) return Boolean.TRUE;
            if ("false".equalsIgnoreCase(s.trim())) return Boolean.FALSE;
        }
        return null;
    }

    private static String firstNonBlank(String a, String b) {
        return a != null && !a.isBlank() ? a : (b != null && !b.isBlank() ? b : null);
    }

    private static <T> T firstNonNull(T a, T b) {
        return a != null ? a : b;
    }
}
