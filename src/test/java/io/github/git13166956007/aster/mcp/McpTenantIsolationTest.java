package io.github.git13166956007.aster.mcp;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class McpTenantIsolationTest {
    @AfterEach
    void cleanup() {
        TenantContext.clear();
    }

    @Test
    void scopedSourcesIsolateIdenticalServerIdsAcrossTenants() {
        String sourceA = McpClientManager.scopedSource("tenant-a", "srv-1");
        String sourceB = McpClientManager.scopedSource("tenant-b", "srv-1");
        assertNotEquals(sourceA, sourceB);
        assertTrue(sourceA.contains("tenant-a"));
        assertTrue(sourceB.contains("tenant-b"));
    }

    @Test
    void connectedServerIdsAreScopedToCurrentTenant() {
        var registry = new McpServerRegistry(new InMemoryMcpServerStore());
        var tools = new io.github.git13166956007.aster.tool.ToolRegistry();
        try (var manager = new McpClientManager(registry, tools, new tools.jackson.databind.ObjectMapper())) {
            TenantContext.set("tenant-a");
            assertFalse(manager.isConnected("srv-1"));
            assertTrue(manager.connectedServerIds().isEmpty());
        }
    }
}
