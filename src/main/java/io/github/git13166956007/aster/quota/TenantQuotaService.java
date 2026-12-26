package io.github.git13166956007.aster.quota;

import io.github.git13166956007.aster.provider.deepseek.ModelQuotaException;
import java.time.Instant;
import java.util.List;
import java.util.Locale;

public final class TenantQuotaService {
    private final TenantQuotaStore store;
    private final ScopedQuotaStore scopedStore;

    public TenantQuotaService(TenantQuotaStore store) {
        this(store, new InMemoryScopedQuotaStore());
    }

    public TenantQuotaService(TenantQuotaStore store, ScopedQuotaStore scopedStore) {
        this.store = store;
        this.scopedStore = scopedStore == null ? new InMemoryScopedQuotaStore() : scopedStore;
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
        validateLimits(dailyTokenLimit, dailyCostLimitUsd);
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

    public synchronized ScopedQuota getScoped(String tenantId, String scopeType, String scopeId) {
        String tenant = normalizeTenant(tenantId);
        String type = ScopedQuota.normalizeScopeType(scopeType);
        String id = normalizeScopeId(scopeId);
        String today = ScopedQuota.todayUtc();
        ScopedQuota existing = scopedStore.find(tenant, type, id);
        if (existing == null) {
            return ScopedQuota.defaults(tenant, type, id);
        }
        ScopedQuota effective = existing.resetIfNewDay(today);
        if (effective != existing) {
            scopedStore.save(effective);
        }
        return effective;
    }

    public synchronized ScopedQuota updateScopedLimits(String tenantId, String scopeType, String scopeId,
                                                       long dailyTokenLimit, double dailyCostLimitUsd) {
        validateLimits(dailyTokenLimit, dailyCostLimitUsd);
        ScopedQuota current = getScoped(tenantId, scopeType, scopeId);
        ScopedQuota updated = new ScopedQuota(
                current.tenantId(),
                current.scopeType(),
                current.scopeId(),
                dailyTokenLimit,
                dailyCostLimitUsd,
                current.tokensUsedToday(),
                current.costUsedTodayUsd(),
                current.usageDate(),
                Instant.now());
        scopedStore.save(updated);
        return updated;
    }

    public synchronized List<ScopedQuota> listScoped(String tenantId, String scopeType) {
        String tenant = normalizeTenant(tenantId);
        String type = ScopedQuota.normalizeScopeType(scopeType);
        String today = ScopedQuota.todayUtc();
        return scopedStore.listByScope(tenant, type).stream()
                .map(q -> {
                    ScopedQuota effective = q.resetIfNewDay(today);
                    if (effective != q) scopedStore.save(effective);
                    return effective;
                })
                .toList();
    }

    public synchronized void checkQuota(String tenantId) {
        TenantQuota quota = get(tenantId);
        checkLimit("租户", quota.dailyTokenLimit(), quota.tokensUsedToday(),
                quota.dailyCostLimitUsd(), quota.costUsedTodayUsd());
    }

    public synchronized void checkScopedQuota(String tenantId, String workspaceId, String userId) {
        checkQuota(tenantId);
        if (workspaceId != null && !workspaceId.isBlank()) {
            ScopedQuota ws = getScoped(tenantId, ScopedQuota.SCOPE_WORKSPACE, workspaceId);
            checkLimit("工作区(" + ws.scopeId() + ")", ws.dailyTokenLimit(), ws.tokensUsedToday(),
                    ws.dailyCostLimitUsd(), ws.costUsedTodayUsd());
        }
        if (userId != null && !userId.isBlank() && !"anonymous".equals(userId)) {
            ScopedQuota user = getScoped(tenantId, ScopedQuota.SCOPE_USER, userId);
            checkLimit("用户(" + user.scopeId() + ")", user.dailyTokenLimit(), user.tokensUsedToday(),
                    user.dailyCostLimitUsd(), user.costUsedTodayUsd());
        }
    }

    public synchronized void recordUsage(String tenantId, long tokens, double estimatedCostUsd) {
        recordScopedUsage(tenantId, null, null, tokens, estimatedCostUsd);
    }

    public synchronized void recordScopedUsage(String tenantId, String workspaceId, String userId,
                                               long tokens, double estimatedCostUsd) {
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
        if (workspaceId != null && !workspaceId.isBlank()) {
            recordScope(tenantId, ScopedQuota.SCOPE_WORKSPACE, workspaceId, safeTokens, safeCost);
        }
        if (userId != null && !userId.isBlank() && !"anonymous".equals(userId)) {
            recordScope(tenantId, ScopedQuota.SCOPE_USER, userId, safeTokens, safeCost);
        }
    }

    private void recordScope(String tenantId, String scopeType, String scopeId, long tokens, double cost) {
        ScopedQuota current = getScoped(tenantId, scopeType, scopeId);
        ScopedQuota updated = new ScopedQuota(
                current.tenantId(),
                current.scopeType(),
                current.scopeId(),
                current.dailyTokenLimit(),
                current.dailyCostLimitUsd(),
                current.tokensUsedToday() + tokens,
                current.costUsedTodayUsd() + cost,
                current.usageDate(),
                Instant.now());
        scopedStore.save(updated);
    }

    private static void checkLimit(String label, long tokenLimit, long tokensUsed,
                                   double costLimit, double costUsed) {
        if (tokenLimit > 0 && tokensUsed >= tokenLimit) {
            throw new ModelQuotaException(String.format(
                    Locale.ROOT,
                    "已达到%s每日 Token 配额上限（%d / %d），请在“统计与成本”中调整配额后重试",
                    label, tokensUsed, tokenLimit));
        }
        if (costLimit > 0 && costUsed >= costLimit) {
            throw new ModelQuotaException(String.format(
                    Locale.ROOT,
                    "已达到%s每日费用配额上限（$%.4f / $%.4f），请在“统计与成本”中调整配额后重试",
                    label, costUsed, costLimit));
        }
    }

    private static void validateLimits(long dailyTokenLimit, double dailyCostLimitUsd) {
        if (dailyTokenLimit < 0) {
            throw new IllegalArgumentException("dailyTokenLimit must be >= 0");
        }
        if (Double.isNaN(dailyCostLimitUsd) || Double.isInfinite(dailyCostLimitUsd) || dailyCostLimitUsd < 0) {
            throw new IllegalArgumentException("dailyCostLimitUsd must be a finite number >= 0");
        }
    }

    private static String normalizeTenant(String tenantId) {
        return tenantId == null || tenantId.isBlank() ? "default" : tenantId.trim();
    }

    private static String normalizeScopeId(String scopeId) {
        if (scopeId == null || scopeId.isBlank()) {
            throw new IllegalArgumentException("scopeId must not be blank");
        }
        return scopeId.trim();
    }
}
