package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.quota.TenantQuota;
import io.github.git13166956007.aster.quota.TenantQuotaService;
import io.github.git13166956007.aster.security.TenantContext;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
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
        long tokenLimit = request == null || request.dailyTokenLimit() == null ? 0L : request.dailyTokenLimit();
        double costLimit = request == null || request.dailyCostLimitUsd() == null ? 0.0 : request.dailyCostLimitUsd();
        try {
            return quotaService.updateLimits(TenantContext.get(), tokenLimit, costLimit);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }
}
