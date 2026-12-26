package io.github.git13166956007.aster.quota;

import io.github.git13166956007.aster.provider.deepseek.ModelQuotaException;
import java.time.Instant;
import java.util.Locale;

public final class TenantQuotaService {
    private final TenantQuotaStore store;

    public TenantQuotaService(TenantQuotaStore store) {
        this.store = store;
    }

    public synchronized TenantQuota get(String tenantId) {
        String key = normalizeTenant(tenantId);
        String today = TenantQuota.todayUtc();
        TenantQuota existing = store.find(key);
        if (existing == null) {
            return TenantQuota.defaults(key);
        }
        TenantQuota effective = existing.resetIfNewDay(today);
        if (effective != existing) {
            store.save(effective);
        }
        return effective;
    }

    public synchronized TenantQuota updateLimits(String tenantId, long dailyTokenLimit, double dailyCostLimitUsd) {
        if (dailyTokenLimit < 0) {
            throw new IllegalArgumentException("dailyTokenLimit must be >= 0");
        }
        if (Double.isNaN(dailyCostLimitUsd) || Double.isInfinite(dailyCostLimitUsd) || dailyCostLimitUsd < 0) {
            throw new IllegalArgumentException("dailyCostLimitUsd must be a finite number >= 0");
        }
        TenantQuota current = get(tenantId);
        TenantQuota updated = new TenantQuota(
                current.tenantId(),
                dailyTokenLimit,
                dailyCostLimitUsd,
                current.tokensUsedToday(),
                current.costUsedTodayUsd(),
                current.usageDate(),
                Instant.now());
        store.save(updated);
        return updated;
    }

    public synchronized void checkQuota(String tenantId) {
        TenantQuota quota = get(tenantId);
        if (quota.dailyTokenLimit() > 0 && quota.tokensUsedToday() >= quota.dailyTokenLimit()) {
            throw new ModelQuotaException(String.format(
                    Locale.ROOT,
                    "已达到租户每日 Token 配额上限（%d / %d），请在“统计与成本”中调整配额后重试",
                    quota.tokensUsedToday(),
                    quota.dailyTokenLimit()));
        }
        if (quota.dailyCostLimitUsd() > 0 && quota.costUsedTodayUsd() >= quota.dailyCostLimitUsd()) {
            throw new ModelQuotaException(String.format(
                    Locale.ROOT,
                    "已达到租户每日费用配额上限（$%.4f / $%.4f），请在“统计与成本”中调整配额后重试",
                    quota.costUsedTodayUsd(),
                    quota.dailyCostLimitUsd()));
        }
    }

    public synchronized void recordUsage(String tenantId, long tokens, double estimatedCostUsd) {
        long safeTokens = Math.max(0L, tokens);
        double safeCost = Double.isFinite(estimatedCostUsd) && estimatedCostUsd > 0 ? estimatedCostUsd : 0.0;
        if (safeTokens == 0L && safeCost == 0.0) {
            return;
        }
        TenantQuota current = get(tenantId);
        TenantQuota updated = new TenantQuota(
                current.tenantId(),
                current.dailyTokenLimit(),
                current.dailyCostLimitUsd(),
                current.tokensUsedToday() + safeTokens,
                current.costUsedTodayUsd() + safeCost,
                current.usageDate(),
                Instant.now());
        store.save(updated);
    }

    private static String normalizeTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default" : tenantId.trim();
    }
}
