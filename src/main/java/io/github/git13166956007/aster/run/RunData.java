package io.github.git13166956007.aster.run;

import java.time.Instant;

record RunData(
        String id,
        String tenantId,
        String parentRunId,
        RunKind kind,
        RunStatus status,
        String conversationId,
        String planId,
        String stepId,
        String agentId,
        String modelId,
        String workspaceId,
        String userId,
        Instant startedAt,
        Instant completedAt,
        String error,
        String output) {
    RunData(String id, String tenantId, String parentRunId, RunKind kind, RunStatus status,
            String conversationId, String planId, String stepId, String agentId, String modelId,
            Instant startedAt, Instant completedAtValue, String errorValue, String outputValue) {
        this(id, tenantId, parentRunId, kind, status, conversationId, planId, stepId, agentId, modelId,
                null, null, startedAt, completedAtValue, errorValue, outputValue);
    }
}
