package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.Executors;

/** Small execution facade used by read-only tools so no tool bypasses WorkspaceSandbox. */
public final class SandboxedCommandRunner {
    private static final java.util.concurrent.ExecutorService READERS = Executors.newCachedThreadPool(runnable -> {
        Thread thread = new Thread(runnable, "aster-sandbox-output");
        thread.setDaemon(true);
        return thread;
    });
    private final WorkspaceRegistry workspaces;
    private final WorkspaceSandbox sandbox;

    public SandboxedCommandRunner(WorkspaceRegistry workspaces, WorkspaceSandbox sandbox) {
        this.workspaces = Objects.requireNonNull(workspaces, "workspaces");
        this.sandbox = Objects.requireNonNull(sandbox, "sandbox");
    }

    public Result run(List<String> command, int timeoutSeconds, int maxOutputBytes) throws Exception {
        WorkspaceProfile workspace = workspaces.current();
        Path root = Path.of(workspace.directory()).toRealPath();
        Process process = sandbox.startReadOnly(command, root, root, workspace.networkName());
        try {
            var output = READERS.submit(() -> read(process.getInputStream(), maxOutputBytes));
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) sandbox.terminate(process);
            Output captured = output.get(2, TimeUnit.SECONDS);
            return new Result(finished ? process.exitValue() : -1, !finished,
                    captured.text(), captured.truncated());
        } catch (Exception exception) {
            sandbox.terminate(process);
            throw exception;
        } finally {
            sandbox.terminate(process);
        }
    }

    private static Output read(InputStream input, int maxOutputBytes) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream(Math.min(maxOutputBytes, 8192));
        byte[] buffer = new byte[4096];
        int remaining = maxOutputBytes;
        boolean truncated = false;
        try (input) {
            int read;
            while ((read = input.read(buffer)) >= 0) {
                int kept = Math.min(remaining, read);
                if (kept > 0) output.write(buffer, 0, kept);
                remaining -= kept;
                if (kept < read) truncated = true;
            }
        }
        return new Output(output.toString(StandardCharsets.UTF_8), truncated);
    }

    public record Result(int exitCode, boolean timedOut, String output, boolean truncated) {
    }

    private record Output(String text, boolean truncated) {
    }
}
