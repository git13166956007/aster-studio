package io.github.git13166956007.aster.run;

public record RunSpec(
        String parentRunId,
        RunKind kind,
        String conversationId,
        String planId,
        String stepId,
        String agentId,
        String modelId,
        String workspaceId,
        String userId) {
    public RunSpec {
        if (kind == null) kind = RunKind.AGENT;
    }

    public static RunSpec standalone() {
        return new RunSpec(null, RunKind.AGENT, null, null, null, null, null, null, null);
    }

    public RunSpec(String parentRunId, RunKind kind, String conversationId, String planId,
                   String stepId, String agentId, String modelId) {
        this(parentRunId, kind, conversationId, planId, stepId, agentId, modelId, null, null);
    }

    public RunSpec(String parentRunId, RunKind kind, String conversationId, String planId,
                   String stepId, String agentId, String modelId, String workspaceId) {
        this(parentRunId, kind, conversationId, planId, stepId, agentId, modelId, workspaceId, null);
    }
}
