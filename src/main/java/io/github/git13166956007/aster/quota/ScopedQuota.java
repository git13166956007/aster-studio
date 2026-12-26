package io.github.git13166956007.aster.quota;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Locale;

/** Daily token and cost quota tracked at TENANT, WORKSPACE, or USER scope. */
public record ScopedQuota(
        String tenantId,
        String scopeType,
        String scopeId,
        long dailyTokenLimit,
        double dailyCostLimitUsd,
        long tokensUsedToday,
        double costUsedTodayUsd,
        String usageDate,
        Instant updatedAt
) {
    public static final String SCOPE_TENANT = "TENANT";
    public static final String SCOPE_WORKSPACE = "WORKSPACE";
    public static final String SCOPE_USER = "USER";

    public static String todayUtc() {
        return LocalDate.now(ZoneOffset.UTC).toString();
    }

    public static String normalizeScopeType(String scopeType) {
        if (scopeType == null || scopeType.isBlank()) {
            throw new IllegalArgumentException("scopeType is required");
        }
        String upper = scopeType.trim().toUpperCase(Locale.ROOT);
        if (SCOPE_TENANT.equals(upper) || SCOPE_WORKSPACE.equals(upper) || SCOPE_USER.equals(upper)) {
            return upper;
        }
        throw new IllegalArgumentException("scopeType must be TENANT, WORKSPACE, or USER");
    }

    public static ScopedQuota defaults(String tenantId, String scopeType, String scopeId) {
        return new ScopedQuota(tenantId, normalizeScopeType(scopeType), scopeId,
                0L, 0.0, 0L, 0.0, todayUtc(), Instant.now());
    }

    public ScopedQuota resetIfNewDay(String today) {
        if (today.equals(usageDate)) {
            return this;
        }
        return new ScopedQuota(tenantId, scopeType, scopeId, dailyTokenLimit, dailyCostLimitUsd,
                0L, 0.0, today, Instant.now());
    }
}
