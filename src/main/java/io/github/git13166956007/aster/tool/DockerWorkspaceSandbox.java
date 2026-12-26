package io.github.git13166956007.aster.tool;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Runs a command in an ephemeral, network-disabled Docker container. */
public final class DockerWorkspaceSandbox implements WorkspaceSandbox {
    static final String ID = "docker";
    private final String image;
    private final String memory;
    private final double cpus;
    private final boolean readOnlyWorkspace;
    private final int pidsLimit;
    private final int temporaryStorageMegabytes;
    private final Map<Process, String> containers = new ConcurrentHashMap<>();

    public DockerWorkspaceSandbox(String image, String memory, double cpus, boolean readOnlyWorkspace) {
        this(image, memory, cpus, readOnlyWorkspace, 128, 64);
    }

    public DockerWorkspaceSandbox(String image, String memory, double cpus, boolean readOnlyWorkspace,
                                  int pidsLimit, int temporaryStorageMegabytes) {
        if (image == null || image.isBlank()) throw new IllegalArgumentException("sandbox image is required");
        if (memory == null || !memory.matches("[1-9][0-9]*[kmgKMG]")) {
            throw new IllegalArgumentException("sandbox memory must match [1-9][0-9]*[kmgKMG]");
        }
        if (!Double.isFinite(cpus) || cpus < 0.1 || cpus > 32) {
            throw new IllegalArgumentException("sandbox cpus must be between 0.1 and 32");
        }
        if (pidsLimit < 8 || pidsLimit > 4096) {
            throw new IllegalArgumentException("sandbox pids limit must be between 8 and 4096");
        }
        if (temporaryStorageMegabytes < 1 || temporaryStorageMegabytes > 4096) {
            throw new IllegalArgumentException("sandbox temporary storage must be between 1 and 4096 MB");
        }
        this.image = image.trim();
        this.memory = memory;
        this.cpus = cpus;
        this.readOnlyWorkspace = readOnlyWorkspace;
        this.pidsLimit = pidsLimit;
        this.temporaryStorageMegabytes = temporaryStorageMegabytes;
    }

    @Override
    public String id() {
        return ID;
    }

    @Override
    public Process start(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                         String networkName) throws IOException {
        return start(commandLine, workspaceRoot, workingDirectory, networkName, false);
    }

    @Override
    public Process startReadOnly(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                                 String networkName) throws IOException {
        return start(commandLine, workspaceRoot, workingDirectory, networkName, true);
    }

    private Process start(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                          String networkName, boolean forceReadOnly) throws IOException {
        validateManagedNetwork(networkName);
        String containerName = "aster-sandbox-" + UUID.randomUUID();
        List<String> dockerCommand = buildCommand(commandLine, workspaceRoot, workingDirectory, containerName,
                networkName, forceReadOnly);
        Process process = new ProcessBuilder(dockerCommand).redirectErrorStream(true).start();
        containers.put(process, containerName);
        // A Docker CLI can exit while its container keeps running (for example
        // if the CLI is killed). Retain the name until cleanup has attempted to
        // stop the container, even when no caller reaches its finally block.
        process.onExit().thenRun(() -> terminate(process));
        return process;
    }

    private static void validateManagedNetwork(String networkName) throws IOException {
        if (networkName == null || networkName.isBlank()) return;
        if (!networkName.matches("aster-exit-[a-z0-9_-]{1,48}")) {
            throw new IOException("workspace network must be an administrator-managed aster-exit-* network");
        }
        Process inspect;
        try {
            inspect = new ProcessBuilder("docker", "network", "inspect", networkName)
                    .redirectErrorStream(true).start();
            if (!inspect.waitFor(5, java.util.concurrent.TimeUnit.SECONDS) || inspect.exitValue() != 0) {
                throw new IOException("workspace network is not registered: " + networkName);
            }
            String details = new String(inspect.getInputStream().readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            if (!details.contains("\"aster.workspace.exit-network\": \"true\"")) {
                throw new IOException("workspace network lacks the managed exit-network label");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("workspace network validation interrupted", exception);
        }
    }

    List<String> buildCommand(List<String> commandLine, Path workingDirectory) {
        return buildCommand(commandLine, workingDirectory, workingDirectory, null, null);
    }

    List<String> buildCommand(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                              String containerName) {
        return buildCommand(commandLine, workspaceRoot, workingDirectory, containerName, null);
    }

    List<String> buildCommand(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                              String containerName, String networkName) {
        return buildCommand(commandLine, workspaceRoot, workingDirectory, containerName, networkName, false);
    }

    List<String> buildCommand(List<String> commandLine, Path workspaceRoot, Path workingDirectory,
                              String containerName, String networkName, boolean forceReadOnly) {
        Path root = workspaceRoot.toAbsolutePath().normalize();
        Path cwd = workingDirectory.toAbsolutePath().normalize();
        if (!cwd.startsWith(root)) {
            throw new IllegalArgumentException("sandbox working directory must be inside workspace root");
        }
        String relativeWorkingDirectory = root.relativize(cwd).toString().replace('\\', '/');
        String containerWorkingDirectory = relativeWorkingDirectory.isBlank()
                ? "/workspace" : "/workspace/" + relativeWorkingDirectory;
        List<String> dockerCommand = new ArrayList<String>();
        dockerCommand.add("docker");
        dockerCommand.add("run");
        dockerCommand.add("--rm");
        if (containerName != null && !containerName.isBlank()) {
            dockerCommand.add("--name=" + containerName);
        }
        if (networkName == null || networkName.isBlank()) {
            dockerCommand.add("--network=none");
        } else {
            if (!networkName.matches("[A-Za-z0-9_.-]{1,64}")) {
                throw new IllegalArgumentException("invalid workspace Docker network name");
            }
            dockerCommand.add("--network=" + networkName);
        }
        dockerCommand.add("--security-opt=no-new-privileges");
        dockerCommand.add("--cap-drop=ALL");
        dockerCommand.add("--pids-limit=" + pidsLimit);
        dockerCommand.add("--ulimit=nofile=256:256");
        dockerCommand.add("--read-only");
        dockerCommand.add("--ipc=none");
        dockerCommand.add("--tmpfs=/tmp:rw,noexec,nosuid,nodev,size=" + temporaryStorageMegabytes + "m");
        dockerCommand.add("--memory=" + memory);
        dockerCommand.add("--cpus=" + cpus);
        String user = hostUser(root);
        if (user != null) dockerCommand.add("--user=" + user);
        // Never include host submounts, which may point outside the workspace.
        // A Docker daemon that cannot enforce this must reject the invocation.
        String source = "source=" + root;
        if (source.indexOf(',') >= 0 || source.indexOf('"') >= 0)
            source = "\"" + source.replace("\"", "\"\"") + "\"";
        dockerCommand.add("--mount=type=bind," + source + ",target=/workspace"
                + (forceReadOnly || readOnlyWorkspace ? ",readonly" : "")
                + ",bind-recursive=disabled,bind-propagation=rprivate");
        dockerCommand.add("--workdir=" + containerWorkingDirectory);
        dockerCommand.add(image);
        dockerCommand.addAll(commandLine);
        return dockerCommand;
    }

    @Override
    public void terminate(Process process) {
        String containerName = process == null ? null : containers.remove(process);
        if (containerName != null) {
            try {
                new ProcessBuilder("docker", "kill", containerName)
                        .redirectErrorStream(true).start().waitFor(3, java.util.concurrent.TimeUnit.SECONDS);
            } catch (Exception ignored) {
                // Fall through to terminating the Docker CLI process as well.
            }
        }
        WorkspaceSandbox.super.terminate(process);
    }

    private static String hostUser(Path root) {
        try {
            Object uid = java.nio.file.Files.getAttribute(root, "unix:uid");
            Object gid = java.nio.file.Files.getAttribute(root, "unix:gid");
            return uid + ":" + gid;
        } catch (Exception ignored) {
            return null;
        }
    }
}
