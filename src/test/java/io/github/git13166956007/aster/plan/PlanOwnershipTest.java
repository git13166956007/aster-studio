package io.github.git13166956007.aster.plan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class PlanOwnershipTest {
    @AfterEach
    void clear() {
        SecurityContext.clear();
    }

    @Test
    void plansAreIsolatedByOwnerWithinATenant() {
        PlanRegistry registry = new PlanRegistry(new InMemoryPlanStore());
        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        Plan plan = registry.create("Alice plan", "Do it", null, null, false,
                List.of(new PlanRegistry.PlanStepInput("Step", "Run", 1)));

        SecurityContext.set(new Principal("bob", "acme", Set.of()));
        assertEquals(0, registry.list().size());
        assertNull(registry.find(plan.id()));
        assertThrows(IllegalArgumentException.class, () -> registry.approve(plan.id()));

        SecurityContext.set(new Principal("alice", "acme", Set.of()));
        assertEquals(plan.id(), registry.find(plan.id()).id());
    }
}
