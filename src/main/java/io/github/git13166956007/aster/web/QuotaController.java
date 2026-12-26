package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.quota.ScopedQuota;
import io.github.git13166956007.aster.quota.TenantQuota;
import io.github.git13166956007.aster.quota.TenantQuotaService;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/quotas")
public final class QuotaController {
    private final TenantQuotaService quotaService;

    public QuotaController(TenantQuotaService quotaService) {
        this.quotaService = quotaService;
    }

    public record UpdateQuotaRequest(Long dailyTokenLimit, Double dailyCostLimitUsd) {}

    @GetMapping
    public TenantQuota get() {
        return quotaService.get(TenantContext.get());
    }

    @PutMapping
    public TenantQuota update(@RequestBody UpdateQuotaRequest request) {
        requireAdmin();
        long tokenLimit = request == null || request.dailyTokenLimit() == null ? 0L : request.dailyTokenLimit();
        double costLimit = request == null || request.dailyCostLimitUsd() == null ? 0.0 : request.dailyCostLimitUsd();
        try {
            return quotaService.updateLimits(TenantContext.get(), tokenLimit, costLimit);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @GetMapping("/breakdown")
    public Map<String, Object> breakdown() {
        var principal = SecurityContext.get();
        if (principal != null && !principal.isAuditor()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "admin or auditor role required");
        }
        String tenantId = TenantContext.get();
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("tenant", quotaService.get(tenantId));
        result.put("workspaces", quotaService.listScoped(tenantId, ScopedQuota.SCOPE_WORKSPACE));
        result.put("users", quotaService.listScoped(tenantId, ScopedQuota.SCOPE_USER));
        return result;
    }

    @PutMapping("/workspaces/{workspaceId}")
    public ScopedQuota updateWorkspace(@PathVariable String workspaceId, @RequestBody UpdateQuotaRequest request) {
        requireAdmin();
        long tokenLimit = request == null || request.dailyTokenLimit() == null ? 0L : request.dailyTokenLimit();
        double costLimit = request == null || request.dailyCostLimitUsd() == null ? 0.0 : request.dailyCostLimitUsd();
        try {
            return quotaService.updateScopedLimits(TenantContext.get(), ScopedQuota.SCOPE_WORKSPACE,
                    workspaceId, tokenLimit, costLimit);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @PutMapping("/users/{userId}")
    public ScopedQuota updateUser(@PathVariable String userId, @RequestBody UpdateQuotaRequest request) {
        requireAdmin();
        long tokenLimit = request == null || request.dailyTokenLimit() == null ? 0L : request.dailyTokenLimit();
        double costLimit = request == null || request.dailyCostLimitUsd() == null ? 0.0 : request.dailyCostLimitUsd();
        try {
            return quotaService.updateScopedLimits(TenantContext.get(), ScopedQuota.SCOPE_USER,
                    userId, tokenLimit, costLimit);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    private static void requireAdmin() {
        var principal = SecurityContext.get();
        if (principal != null && !principal.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "admin role required");
        }
    }
}
