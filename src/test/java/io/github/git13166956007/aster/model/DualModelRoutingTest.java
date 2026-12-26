package io.github.git13166956007.aster.model;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.git13166956007.aster.agent.AgentMode;
import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.security.TenantContext;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DualModelRoutingTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void routesByAgentModeAndRespectsExplicitOverrideAndTenants() {
        DualModelRoutingService service = new DualModelRoutingService(DualModelRoutingConfig.disabled());
        TenantContext.set("tenant-a");
        service.update(new DualModelRoutingConfig("strong-plan-model", "fast-exec-model", true));

        assertThat(service.resolveModelId(AgentMode.PLANNING, null)).isEqualTo("strong-plan-model");
        assertThat(service.resolveModelId(AgentMode.EXECUTION, null)).isEqualTo("fast-exec-model");
        assertThat(service.resolveModelId(AgentMode.CHAT, null)).isNull();
        assertThat(service.resolveModelId(AgentMode.EXECUTION, "override-model")).isEqualTo("override-model");

        TenantContext.set("tenant-b");
        assertThat(service.resolveModelId(AgentMode.PLANNING, null)).isNull();
    }

    @Test
    void tracksCachedPromptTokensInModelUsage() {
        ModelRegistry registry = new ModelRegistry(
                new InMemoryModelProfileStore(), new InMemoryModelHealthStore(), new InMemoryModelUsageStore(),
                "https://api.deepseek.com", "deepseek", "deepseek-v4-flash", "mock", "", 0);
        ModelProfile profile = registry.list().get(0);
        ModelResponse response = new ModelResponse("ok", List.of(), "stop", 1000, 200, 1200, null, 750);
        registry.recordUsage(profile.id(), List.of(ChatMessage.user("hi")), response);

        ModelUsage usage = registry.usage(profile.id());
        assertThat(usage.promptTokens()).isEqualTo(1000);
        assertThat(usage.cachedPromptTokens()).isEqualTo(750);
    }
}
