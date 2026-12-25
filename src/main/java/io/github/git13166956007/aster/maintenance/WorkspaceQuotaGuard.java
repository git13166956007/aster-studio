package io.github.git13166956007.aster.maintenance;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.file.Path;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/** Preflight guard for per-workspace storage growth. */
public final class WorkspaceQuotaGuard {
    private static final java.util.concurrent.ScheduledExecutorService WATCHER =
            Executors.newSingleThreadScheduledExecutor(task -> {
                Thread thread = new Thread(task, "aster-workspace-quota");
                thread.setDaemon(true);
                return thread;
            });
    private final WorkspaceRegistry workspaces;
    private final WorkspaceUsageService usage;
    private final long maxTotalBytes;

    public WorkspaceQuotaGuard(WorkspaceRegistry workspaces, WorkspaceUsageService usage, long maxTotalBytes) {
        if (maxTotalBytes < 1) throw new IllegalArgumentException("workspace max-total-bytes must be positive");
        this.workspaces = workspaces;
        this.usage = usage;
        this.maxTotalBytes = maxTotalBytes;
    }

    public void assertAvailableFor(long additionalBytes) throws Exception {
        WorkspaceProfile profile = workspaces.current();
        long current = usage.bytes(Path.of(profile.directory()));
        if (additionalBytes < 0 || current > maxTotalBytes || additionalBytes > maxTotalBytes - current) {
            throw new IllegalStateException("workspace storage quota exceeded");
        }
    }

    public AutoCloseable watch(Path root, Process process, Runnable terminate) {
        var future = WATCHER.scheduleAtFixedRate(() -> {
            if (!process.isAlive()) return;
            try {
                if (usage.bytes(root) > maxTotalBytes) terminate.run();
            } catch (Exception ignored) {
                // Unknown usage must not allow a process to keep writing indefinitely.
                terminate.run();
            }
        }, 100, 100, TimeUnit.MILLISECONDS);
        return () -> future.cancel(false);
    }
}
