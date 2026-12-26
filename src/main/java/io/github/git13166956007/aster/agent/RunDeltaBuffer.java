package io.github.git13166956007.aster.agent;

import io.github.git13166956007.aster.run.RunManager;
import io.github.git13166956007.aster.security.TenantContext;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/** Streams immediately and periodically persists the current bounded content block. */
final class RunDeltaBuffer {
    private static final ScheduledExecutorService FLUSHER =
            Executors.newScheduledThreadPool(2, task -> {
                Thread thread = new Thread(task, "aster-run-text-flush");
                thread.setDaemon(true);
                return thread;
            });
    private final String runId;
    private final RunManager runManager;
    private final AgentStreamListener listener;
    private final String tenant;
    private final ScheduledFuture<?> periodic;
    private Exception writeFailure;
    private boolean sawText;
    private boolean sawReasoning;
    private boolean closed;

    RunDeltaBuffer(String runId, RunManager runManager, AgentStreamListener listener) {
        this.runId = runId;
        this.runManager = runManager;
        this.listener = listener;
        this.tenant = TenantContext.get();
        this.periodic = runId == null || runManager == null ? null
                : FLUSHER.scheduleWithFixedDelay(this::flushPeriodic, 1, 1, TimeUnit.SECONDS);
    }

    synchronized void text(String delta) {
        publish("model_delta", delta, false);
    }

    synchronized void reasoning(String delta) {
        publish("reasoning_delta", delta, true);
    }

    private void publish(String type, String delta, boolean reasoning) {
        if (closed || delta == null || delta.isEmpty()) return;
        if (writeFailure != null) throw new IllegalStateException("failed to persist run text", writeFailure);
        if (runId != null && runManager != null) {
            try { runManager.textDelta(runId, type, delta); }
            catch (Exception exception) { throw new IllegalStateException("failed to record run text", exception); }
        }
        if (reasoning) {
            sawReasoning = true;
            listener.onReasoning(delta);
        } else {
            sawText = true;
            listener.onText(delta);
        }
    }

    synchronized void emitMissing(ModelResponse response, ModelStreamListener source) {
        if (response == null) return;
        if (!sawReasoning && response.reasoningContent() != null) source.onReasoning(response.reasoningContent());
        if (!sawText && response.content() != null) source.onText(response.content());
    }

    private synchronized void flushPeriodic() {
        if (closed || writeFailure != null) return;
        TenantContext.set(tenant);
        try { runManager.flushText(runId); }
        catch (Exception exception) { writeFailure = exception; }
        finally { TenantContext.clear(); }
    }

    synchronized void flushAll() {
        if (closed) return;
        closed = true;
        if (periodic != null) periodic.cancel(false);
        try {
            if (runId != null && runManager != null) runManager.finishText(runId);
            if (writeFailure != null) throw new IllegalStateException("failed to persist run text", writeFailure);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to finish run text", exception);
        }
    }
}
