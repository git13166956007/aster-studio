package io.github.git13166956007.aster.tool;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Creates an isolated process for a workspace command. */
public interface WorkspaceSandbox {
    String id();

    /**
     * Starts a command with {@code workspaceRoot} as the only workspace-visible
     * directory and {@code workingDirectory} as its initial directory.
     */
    default Process start(List<String> commandLine, Path workspaceRoot, Path workingDirectory) throws IOException {
        return start(commandLine, workspaceRoot, workingDirectory, null);
    }

    Process start(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                  String networkName) throws IOException;

    /** Starts an inspection command with the workspace and nested mounts read-only. */
    default Process startReadOnly(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                                  String networkName) throws IOException {
        throw new IOException("this sandbox cannot guarantee a read-only workspace");
    }

    /** Terminates the complete process tree or container started by this sandbox. */
    default void terminate(Process process) {
        if (process == null) return;
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }
}
