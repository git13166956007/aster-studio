package io.github.git13166956007.aster.quota;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.provider.deepseek.ModelQuotaException;
import org.junit.jupiter.api.Test;

class ScopedQuotaServiceTest {
    @Test
    void enforcesTenantWorkspaceAndUserQuotasIndependently() {
        TenantQuotaService service = new TenantQuotaService(
                new InMemoryTenantQuotaStore(),
                new InMemoryScopedQuotaStore());

        service.updateLimits("acme", 1000, 10.0);
        service.updateScopedLimits("acme", ScopedQuota.SCOPE_WORKSPACE, "ws-1", 500, 5.0);
        service.updateScopedLimits("acme", ScopedQuota.SCOPE_USER, "alice", 200, 1.0);

        service.checkScopedQuota("acme", "ws-1", "alice");
        service.recordScopedUsage("acme", "ws-1", "alice", 200, 0.2);

        // Alice hit her user cap (200), but Bob in ws-1 is still allowed.
        ModelQuotaException userEx = assertThrows(ModelQuotaException.class,
                () -> service.checkScopedQuota("acme", "ws-1", "alice"));
        assertTrue(userEx.getMessage().contains("alice"));
        assertDoesNotThrow(() -> service.checkScopedQuota("acme", "ws-1", "bob"));

        // Bob consumes remaining workspace quota (300 -> total 500).
        service.recordScopedUsage("acme", "ws-1", "bob", 300, 0.3);
        ModelQuotaException wsEx = assertThrows(ModelQuotaException.class,
                () -> service.checkScopedQuota("acme", "ws-1", "bob"));
        assertTrue(wsEx.getMessage().contains("ws-1"));

        // Different workspace still has tenant headroom (500 / 1000).
        assertDoesNotThrow(() -> service.checkScopedQuota("acme", "ws-2", "bob"));
        assertEquals(500, service.get("acme").tokensUsedToday());
        assertEquals(1, service.listScoped("acme", ScopedQuota.SCOPE_WORKSPACE).size());
        assertEquals(2, service.listScoped("acme", ScopedQuota.SCOPE_USER).size());
    }
}
