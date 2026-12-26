package io.github.git13166956007.aster.model;

/** Per-tenant Plan/Execute dual-model routing configuration. */
public record DualModelRoutingConfig(
        String planningModelId,
        String executionModelId,
        boolean escalateToPlanningOnFailure) {

    public static DualModelRoutingConfig disabled() {
        return new DualModelRoutingConfig(null, null, true);
    }
}
