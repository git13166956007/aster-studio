package io.github.git13166956007.aster.hook;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.git13166956007.aster.security.InMemoryAuditLogger;
import io.github.git13166956007.aster.security.TenantContext;
import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.tool.ToolRegistry;
import java.time.Instant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class HookEngineTest {
    private final ObjectMapper mapper = new ObjectMapper();

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void blocksMatchingPreToolUseAndRespectsTenantIsolation() throws Exception {
        InMemoryAuditLogger audit = new InMemoryAuditLogger(100);
        HookEngine engine = new HookEngine(new InMemoryHookStore(), audit);

        TenantContext.set("tenant-a");
        engine.save(new HookRule(null, "Block rm", HookEvent.PRE_TOOL_USE, "workspace_*",
                "rm -rf", HookAction.BLOCK, null, "dangerous command blocked", true,
                Instant.now(), Instant.now()));

        ToolRegistry registry = new ToolRegistry();
        registry.setHookEngine(engine);
        registry.register(new ToolDefinition("workspace_exec", "exec",
                (ObjectNode) mapper.readTree("{\"type\":\"object\"}")), args -> "executed");

        ObjectNode dangerous = (ObjectNode) mapper.readTree("{\"command\":\"rm -rf /\"}");
        ObjectNode safe = (ObjectNode) mapper.readTree("{\"command\":\"ls -la\"}");

        assertThatThrownBy(() -> registry.execute("workspace_exec", dangerous))
                .isInstanceOf(SecurityException.class)
                .hasMessageContaining("dangerous command blocked");
        assertThat(registry.execute("workspace_exec", safe)).isEqualTo("executed");

        // Tenant B is not affected by Tenant A's hook rule.
        TenantContext.set("tenant-b");
        assertThat(registry.execute("workspace_exec", dangerous)).isEqualTo("executed");
    }
}
