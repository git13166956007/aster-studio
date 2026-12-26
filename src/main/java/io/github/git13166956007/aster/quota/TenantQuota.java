package io.github.git13166956007.aster.quota;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;

public record TenantQuota(
        String tenantId,
        long dailyTokenLimit,
        double dailyCostLimitUsd,
        long tokensUsedToday,
        double costUsedTodayUsd,
        String usageDate,
        Instant updatedAt
) {
    public static String todayUtc() {
        return LocalDate.now(ZoneOffset.UTC).toString();
    }

    public static TenantQuota defaults(String tenantId) {
        return new TenantQuota(tenantId, 0L, 0.0, 0L, 0.0, todayUtc(), Instant.now());
    }

    public TenantQuota resetIfNewDay(String today) {
        if (today.equals(usageDate)) {
            return this;
        }
        return new TenantQuota(tenantId, dailyTokenLimit, dailyCostLimitUsd, 0L, 0.0, today, Instant.now());
    }
}
