package io.github.git13166956007.aster.schedule;

import io.github.git13166956007.aster.agent.AgentLoop;
import io.github.git13166956007.aster.agent.AgentMode;
import io.github.git13166956007.aster.agent.AgentRunContext;
import io.github.git13166956007.aster.agent.AgentRunResult;
import io.github.git13166956007.aster.security.ApprovalMode;
import io.github.git13166956007.aster.security.TenantContext;
import io.github.git13166956007.aster.webhook.WebhookDispatcher;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.springframework.scheduling.support.CronExpression;

/** Manages tenant-scoped Cron scheduled jobs and dispatches them asynchronously via AgentLoop. */
public final class ScheduledJobService implements AutoCloseable {
    private final ScheduledJobStore store;
    private final AgentLoop agentLoop;
    private final WebhookDispatcher webhookDispatcher;
    private final ScheduledExecutorService scheduler;

    public ScheduledJobService(ScheduledJobStore store, AgentLoop agentLoop,
                               WebhookDispatcher webhookDispatcher, boolean startScheduler) {
        this.store = store == null ? new InMemoryScheduledJobStore() : store;
        this.agentLoop = agentLoop;
        this.webhookDispatcher = webhookDispatcher;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "aster-scheduler");
            t.setDaemon(true);
            return t;
        });
        if (startScheduler) {
            this.scheduler.scheduleAtFixedRate(this::tickSafe, 60, 60, TimeUnit.SECONDS);
        }
    }

    public static String normalizeCron(String expression) {
        if (expression == null || expression.isBlank()) {
            throw new IllegalArgumentException("cronExpression is required");
        }
        String trimmed = expression.trim().replaceAll("\\s+", " ");
        String[] parts = trimmed.split(" ");
        String candidate = parts.length == 5 ? "0 " + trimmed : trimmed;
        CronExpression.parse(candidate);
        return candidate;
    }

    public List<ScheduledJob> list() {
        return store.list(TenantContext.get());
    }

    public Optional<ScheduledJob> find(String id) {
        return store.find(TenantContext.get(), id);
    }

    public ScheduledJob create(String name, String prompt, String cronExpression,
                               String agentId, String modelId, String mode, boolean enabled) {
        String normalizedCron = normalizeCron(cronExpression);
        ScheduledJob job = new ScheduledJob(
                null, TenantContext.get(), name.trim(), prompt.trim(), normalizedCron,
                blankToNull(agentId), blankToNull(modelId), blankToNull(mode), enabled,
                null, null, null, Instant.now(), Instant.now());
        store.save(job);
        return job;
    }

    public ScheduledJob update(String id, String name, String prompt, String cronExpression,
                               String agentId, String modelId, String mode, Boolean enabled) {
        ScheduledJob existing = store.find(TenantContext.get(), id)
                .orElseThrow(() -> new IllegalArgumentException("unknown schedule: " + id));
        String nextCron = cronExpression == null || cronExpression.isBlank()
                ? existing.cronExpression() : normalizeCron(cronExpression);
        ScheduledJob updated = new ScheduledJob(
                existing.id(),
                existing.tenantId(),
                name == null || name.isBlank() ? existing.name() : name.trim(),
                prompt == null || prompt.isBlank() ? existing.prompt() : prompt.trim(),
                nextCron,
                agentId == null ? existing.agentId() : blankToNull(agentId),
                modelId == null ? existing.modelId() : blankToNull(modelId),
                mode == null || mode.isBlank() ? existing.mode() : mode.trim(),
                enabled == null ? existing.enabled() : enabled,
                existing.lastRunAt(),
                existing.lastRunId(),
                existing.lastStatus(),
                existing.createdAt(),
                Instant.now());
        store.save(updated);
        return updated;
    }

    public boolean delete(String id) {
        return store.delete(TenantContext.get(), id);
    }

    public ScheduledJob triggerNow(String id) {
        ScheduledJob job = store.find(TenantContext.get(), id)
                .orElseThrow(() -> new IllegalArgumentException("unknown schedule: " + id));
        ScheduledJob running = withStatus(job, Instant.now(), job.lastRunId(), "RUNNING");
        store.save(running);
        CompletableFuture.runAsync(() -> executeJob(running));
        return running;
    }

    private void tickSafe() {
        try {
            Instant now = Instant.now();
            ZoneId zone = ZoneId.systemDefault();
            for (ScheduledJob job : store.listAll()) {
                if (!job.enabled()) continue;
                try {
                    CronExpression cron = CronExpression.parse(job.cronExpression());
                    Instant reference = job.lastRunAt() == null ? now.minusSeconds(120) : job.lastRunAt();
                    LocalDateTime next = cron.next(LocalDateTime.ofInstant(reference, zone));
                    if (next != null && !next.atZone(zone).toInstant().isAfter(now)) {
                        ScheduledJob marked = withStatus(job, now, job.lastRunId(), "RUNNING");
                        store.save(marked);
                        CompletableFuture.runAsync(() -> executeJob(marked));
                    }
                } catch (Exception ignored) {
                    // Ignore malformed stored cron entries during background tick.
                }
            }
        } catch (Exception ignored) {
            // Keep scheduler alive across transient DB errors.
        }
    }

    private void executeJob(ScheduledJob job) {
        TenantContext.set(job.tenantId());
        try {
            if (agentLoop == null) {
                throw new IllegalStateException("agent loop unavailable");
            }
            AgentMode mode = AgentMode.parse(job.mode());
            AgentRunResult result = agentLoop.runDetailed(
                    job.prompt(), null, List.of(), job.modelId(), job.agentId(),
                    mode, "schedule", job.id(), AgentRunContext.standalone(), ApprovalMode.RISKY_ONLY);
            ScheduledJob done = withStatus(job, Instant.now(), result.runId(), "COMPLETED");
            store.save(done);
            if (webhookDispatcher != null) {
                webhookDispatcher.dispatchForTenant(job.tenantId(), "schedule.completed",
                        Map.of("jobId", job.id(), "name", job.name(), "runId", String.valueOf(result.runId())));
            }
        } catch (Exception e) {
            ScheduledJob failed = withStatus(job, Instant.now(), job.lastRunId(), "FAILED");
            store.save(failed);
            if (webhookDispatcher != null) {
                webhookDispatcher.dispatchForTenant(job.tenantId(), "schedule.failed",
                        Map.of("jobId", job.id(), "name", job.name(), "error", String.valueOf(e.getMessage())));
            }
        } finally {
            TenantContext.clear();
        }
    }

    private static ScheduledJob withStatus(ScheduledJob job, Instant lastRunAt, String lastRunId, String status) {
        return new ScheduledJob(job.id(), job.tenantId(), job.name(), job.prompt(), job.cronExpression(),
                job.agentId(), job.modelId(), job.mode(), job.enabled(),
                lastRunAt, lastRunId, status, job.createdAt(), Instant.now());
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    @Override
    public void close() {
        scheduler.shutdownNow();
    }
}
