package io.github.git13166956007.aster.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.github.git13166956007.aster.agent.AgentLoop;
import io.github.git13166956007.aster.core.scope.Scope;
import io.github.git13166956007.aster.security.InMemoryAuditLogger;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

class ImApprovalControllerTest {

    @Test
    void echoesFeishuChallengeWithoutSecret() {
        try (AgentLoop loop = new AgentLoop(new Scope("test"), 4)) {
            ImApprovalController controller = new ImApprovalController(loop, new InMemoryAuditLogger(50), "");
            Map<String, Object> result = controller.callback(Map.of("challenge", "abc-123"), null);
            assertEquals("abc-123", result.get("challenge"));
        }
    }

    @Test
    void rejectsInvalidOrMissingTokenWhenSecretConfigured() {
        try (AgentLoop loop = new AgentLoop(new Scope("test"), 4)) {
            InMemoryAuditLogger audit = new InMemoryAuditLogger(50);
            ImApprovalController controller = new ImApprovalController(loop, audit, "super-secret");

            ResponseStatusException missing = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.callback(Map.of("runId", "r1", "approved", true), null));
            assertEquals(HttpStatus.FORBIDDEN, missing.getStatusCode());

            ResponseStatusException wrong = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.callback(Map.of("runId", "r1", "approved", true), "wrong-secret"));
            assertEquals(HttpStatus.FORBIDDEN, wrong.getStatusCode());
            assertTrue(audit.recentForTenant("default").stream().anyMatch(e -> "IM_APPROVAL_CALLBACK".equals(e.action())));
        }
    }

    @Test
    void acceptsValidSecretInHeaderOrBodyAndValidatesPayload() {
        try (AgentLoop loop = new AgentLoop(new Scope("test"), 4)) {
            ImApprovalController controller = new ImApprovalController(loop, new InMemoryAuditLogger(50), "secret-xyz");

            Map<String, Object> challenge = controller.callback(
                    Map.of("challenge", "ok-challenge", "token", "secret-xyz"), null);
            assertEquals("ok-challenge", challenge.get("challenge"));

            ResponseStatusException missingRun = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.callback(Map.of("approved", true), "secret-xyz"));
            assertEquals(HttpStatus.BAD_REQUEST, missingRun.getStatusCode());

            // Valid Feishu card action payload reaches AgentLoop and returns CONFLICT when no run is pending.
            ResponseStatusException noPending = assertThrows(
                    ResponseStatusException.class,
                    () -> controller.callback(Map.of(
                            "action", Map.of("value", Map.of(
                                    "runId", "missing-run",
                                    "approved", true,
                                    "scope", "session"))),
                            "secret-xyz"));
            assertEquals(HttpStatus.CONFLICT, noPending.getStatusCode());
        }
    }
}
