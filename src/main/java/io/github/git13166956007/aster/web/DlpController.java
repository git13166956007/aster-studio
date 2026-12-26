package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.DlpPolicy;
import io.github.git13166956007.aster.security.DlpService;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import java.time.Instant;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/dlp")
public final class DlpController {
    private final DlpService dlpService;
    private final AuditLogger auditLogger;

    public DlpController(DlpService dlpService, AuditLogger auditLogger) {
        this.dlpService = dlpService;
        this.auditLogger = auditLogger;
    }

    public record UpdateDlpPolicyRequest(String mode, Boolean detectSecrets, Boolean detectPii,
                                         List<String> customPatterns) {}

    @GetMapping("/policy")
    public DlpPolicy getPolicy() {
        return dlpService.getPolicy(TenantContext.get());
    }

    @PutMapping("/policy")
    public DlpPolicy updatePolicy(@RequestBody UpdateDlpPolicyRequest request) {
        var principal = SecurityContext.get();
        if (principal != null && !principal.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "admin role required");
        }
        String tenantId = TenantContext.get();
        try {
            DlpPolicy policy = new DlpPolicy(
                    tenantId,
                    request == null ? DlpPolicy.MODE_OFF : request.mode(),
                    request == null || request.detectSecrets() == null || request.detectSecrets(),
                    request == null || request.detectPii() == null || request.detectPii(),
                    request == null ? List.of() : request.customPatterns(),
                    Instant.now());
            DlpPolicy saved = dlpService.updatePolicy(tenantId, policy);
            auditLogger.logAllowed(principal, "DLP_POLICY_UPDATE", "dlp_policy", tenantId,
                    "mode=" + saved.mode() + ",secrets=" + saved.detectSecrets()
                            + ",pii=" + saved.detectPii() + ",custom=" + saved.customPatterns().size());
            return saved;
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }
}
