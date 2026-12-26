package io.github.git13166956007.aster.quota;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.git13166956007.aster.provider.deepseek.ModelQuotaException;
import java.time.Instant;
import org.junit.jupiter.api.Test;

class TenantQuotaServiceTest {

    @Test
    void defaultsAreUnlimitedAndIsolatedPerTenant() {
        TenantQuotaService service = new TenantQuotaService(new InMemoryTenantQuotaStore());
        TenantQuota a = service.get("tenant-a");
        assertEquals("tenant-a", a.tenantId());
        assertEquals(0L, a.dailyTokenLimit());
        assertEquals(0.0, a.dailyCostLimitUsd());

        service.updateLimits("tenant-a", 1000L, 1.0);
        service.recordUsage("tenant-a", 1200L, 0.2);

        assertThrows(ModelQuotaException.class, () -> service.checkQuota("tenant-a"));
        assertDoesNotThrow(() -> service.checkQuota("tenant-b"));
    }

    @Test
    void enforcesDailyCostLimit() {
        TenantQuotaService service = new TenantQuotaService(new InMemoryTenantQuotaStore());
        service.updateLimits("default", 0L, 0.50);
        service.recordUsage("default", 500L, 0.49);
        assertDoesNotThrow(() -> service.checkQuota("default"));

        service.recordUsage("default", 100L, 0.02);
        assertThrows(ModelQuotaException.class, () -> service.checkQuota("default"));
    }

    @Test
    void resetsUsageCountersOnNewUtcDay() {
        InMemoryTenantQuotaStore store = new InMemoryTenantQuotaStore();
        store.save(new TenantQuota("t1", 100L, 1.0, 150L, 2.0, "2020-01-01", Instant.now()));
        TenantQuotaService service = new TenantQuotaService(store);

        TenantQuota current = service.get("t1");
        assertEquals(0L, current.tokensUsedToday());
        assertEquals(0.0, current.costUsedTodayUsd());
        assertEquals(TenantQuota.todayUtc(), current.usageDate());
        assertDoesNotThrow(() -> service.checkQuota("t1"));
    }

    @Test
    void rejectsNegativeLimits() {
        TenantQuotaService service = new TenantQuotaService(new InMemoryTenantQuotaStore());
        assertThrows(IllegalArgumentException.class, () -> service.updateLimits("t1", -1L, 0.0));
        assertThrows(IllegalArgumentException.class, () -> service.updateLimits("t1", 0L, -0.5));
        assertThrows(IllegalArgumentException.class, () -> service.updateLimits("t1", 0L, Double.NaN));
    }
}
