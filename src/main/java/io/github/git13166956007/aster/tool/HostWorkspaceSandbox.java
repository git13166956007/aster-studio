package io.github.git13166956007.aster.tool;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

/** Direct execution on the host. Kept for development and trusted configurations. */
public final class HostWorkspaceSandbox implements WorkspaceSandbox {
    static final String ID = "host";

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Process start(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                         String networkName) throws IOException {
        if (networkName != null && !networkName.isBlank()) {
            throw new IllegalArgumentException("host sandbox does not support workspace network policy");
        }
        return new ProcessBuilder(commandLine).directory(workingDirectory.toFile()).redirectErrorStream(true).start();
    }
}
