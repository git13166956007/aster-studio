package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceMember;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import io.github.git13166956007.aster.maintenance.WorkspaceQuotaGuard;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Executes explicitly allowlisted programs from the configured workspace.
 * Commands are passed directly to the selected sandbox, or ProcessBuilder on the host;
 * no shell is used to combine arguments.
 */
public final class WorkspaceProcessToolProvider implements AutoCloseable {
    private static final String SOURCE = "workspace-process";
    private static final int MAX_ARGUMENTS = 64;
    private static final int MAX_ARGUMENT_LENGTH = 4096;
    private final WorkspaceRegistry workspaces;
    private final WorkspaceProfile fixedProfile;
    private final ObjectMapper objectMapper;
    private final ExecutorService readers = Executors.newCachedThreadPool();
    private final WorkspaceSandbox sandbox;
    private final WorkspaceQuotaGuard quota;

    public WorkspaceProcessToolProvider(Path root, Set<String> allowedCommands, int maxTimeoutSeconds,
                                        long maxOutputBytes, ObjectMapper objectMapper,
                                        WorkspaceSandbox sandbox) {
        this(root, allowedCommands, maxTimeoutSeconds, maxOutputBytes, objectMapper, sandbox, null);
    }

    public WorkspaceProcessToolProvider(Path root, Set<String> allowedCommands, int maxTimeoutSeconds,
                                        long maxOutputBytes, ObjectMapper objectMapper,
                                        WorkspaceSandbox sandbox, WorkspaceQuotaGuard quota) {
        Path initialized = initializeRoot(root);
        validateTimeout(maxTimeoutSeconds);
        validateBytes(maxOutputBytes);
        this.workspaces = null;
        this.sandbox = Objects.requireNonNull(sandbox, "sandbox");
        this.quota = quota;
        this.fixedProfile = new WorkspaceProfile("fixed", "Fixed workspace", initialized.toString(), true, true,
                false, 1_000_000, 1_000_000, maxTimeoutSeconds, maxOutputBytes, normalizeCommands(allowedCommands));
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
    }

    public WorkspaceProcessToolProvider(WorkspaceRegistry workspaces, ObjectMapper objectMapper,
                                        WorkspaceSandbox sandbox) {
        this(workspaces, objectMapper, sandbox, null);
    }

    public WorkspaceProcessToolProvider(WorkspaceRegistry workspaces, ObjectMapper objectMapper,
                                        WorkspaceSandbox sandbox, WorkspaceQuotaGuard quota) {
        this.workspaces = workspaces;
        this.fixedProfile = null;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.sandbox = Objects.requireNonNull(sandbox, "sandbox");
        this.quota = quota;
    }

    public void register(ToolRegistry tools) {
        Objects.requireNonNull(tools, "tools");
        tools.registerExternal(new ToolDefinition("workspace_exec",
                "Run an allowlisted program in the configured workspace.", schema(objectMapper)),
                this::execute, SOURCE, true);
    }

    private String execute(JsonNode arguments) throws Exception {
        if (arguments == null || !arguments.isObject()) {
            throw new IllegalArgumentException("workspace_exec arguments must be an object");
        }
        String command = arguments.path("command").asText(null);
        if (command == null || command.isBlank()) throw new IllegalArgumentException("command is required");
        command = command.trim();
        WorkspaceProfile profile = profile();
        requireWorkspaceWriter();
        if (command.contains("/") || command.contains("\\") || !profile.allowedCommands().contains(command)) {
            throw new IllegalArgumentException("command is not allowlisted: " + command);
        }

        List<String> commandLine = new ArrayList<String>();
        commandLine.add(command);
        JsonNode values = arguments.path("arguments");
        if (!values.isMissingNode() && !values.isNull()) {
            if (!values.isArray()) throw new IllegalArgumentException("arguments must be an array");
            if (values.size() > MAX_ARGUMENTS) throw new IllegalArgumentException("too many process arguments");
            for (JsonNode value : values) {
                if (!value.isTextual() || value.asText().length() > MAX_ARGUMENT_LENGTH) {
                    throw new IllegalArgumentException("process arguments must be short strings");
                }
                commandLine.add(value.asText());
            }
        }
        int timeoutSeconds = arguments.path("timeoutSeconds").asInt(profile.maxProcessTimeoutSeconds());
        if (timeoutSeconds < 1 || timeoutSeconds > profile.maxProcessTimeoutSeconds()) {
            throw new IllegalArgumentException("timeoutSeconds must be between 1 and " + profile.maxProcessTimeoutSeconds());
        }

        long maxOutputBytes = profile.maxProcessOutputBytes();
        if (quota != null) quota.assertAvailableFor(Math.max(1024, maxOutputBytes));
        Path workspaceRoot = Path.of(profile.directory()).toRealPath();
        Path outputFile = outputFile(workspaceRoot, profile.id());
        try (var artifact = openSafeOutput(workspaceRoot, outputFile.getFileName())) {
            Process process = sandbox.start(commandLine, workspaceRoot, workspaceRoot, profile.networkName());
            AutoCloseable quotaWatch = null;
            Future<ProcessOutput> output = null;
            try {
            quotaWatch = quota == null ? () -> { }
                    : quota.watch(workspaceRoot, process, () -> sandbox.terminate(process));
            output = readers.submit(() -> readOutput(process.getInputStream(), maxOutputBytes, artifact.stream(),
                    artifact.persisted() ? outputFile.getFileName().toString() : null));
            boolean finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS);
            if (!finished) terminate(process);
            ProcessOutput captured = output.get(5, TimeUnit.SECONDS);

            ObjectNode result = objectMapper.createObjectNode();
            result.put("command", command);
            ArrayNode args = result.putArray("arguments");
            commandLine.subList(1, commandLine.size()).forEach(args::add);
            result.put("exitCode", finished ? process.exitValue() : -1);
            result.put("timedOut", !finished);
            result.put("sandbox", sandbox.id());
            result.put("truncated", captured.truncated());
            if (captured.artifactPath() != null) result.put("outputArtifact", captured.artifactPath());
            result.put("output", captured.text());
            return objectMapper.writeValueAsString(result);
        } catch (InterruptedException exception) {
            if (output != null) output.cancel(true);
            terminate(process);
            Thread.currentThread().interrupt();
            throw exception;
        } catch (Exception exception) {
            if (output != null) output.cancel(true);
            terminate(process);
            throw exception;
        } finally {
            if (quotaWatch != null) try { quotaWatch.close(); } catch (Exception ignored) { }
            if (process.isAlive()) terminate(process);
        }
        }
    }

    private ProcessOutput readOutput(InputStream input, long maxOutputBytes, java.io.OutputStream destination,
                                     String outputName) throws IOException {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (var artifact = new BoundedArtifactOutputStream(destination, 10_000_000)) {
            byte[] buffer = new byte[8192];
            long remaining = maxOutputBytes;
            boolean truncated = false;
            int read;
            while ((read = input.read(buffer)) != -1) {
                artifact.write(buffer, 0, read);
                if (remaining > 0) {
                    int kept = (int) Math.min(remaining, read);
                    output.write(buffer, 0, kept);
                    remaining -= kept;
                    if (kept < read) truncated = true;
                } else {
                    truncated = true;
                }
            }
            return new ProcessOutput(output.toString(StandardCharsets.UTF_8), truncated,
                    outputName == null ? null : ".aster/tool-output/" + outputName);
        }
    }

    private static SafeOutput openSafeOutput(Path workspaceRoot, Path name) throws IOException {
        try (var openedRoot = Files.newDirectoryStream(workspaceRoot)) {
            if (!(openedRoot instanceof java.nio.file.SecureDirectoryStream<Path> root)) {
                if (MacSafeFileChannel.supported()) {
                    Path outputDirectory = Path.of(".aster", "tool-output");
                    MacSafeDirectory.ensure(workspaceRoot, outputDirectory);
                    var channel = MacSafeFileChannel.open(workspaceRoot, outputDirectory.resolve(name), Set.of(
                            java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE));
                    return new SafeOutput(java.nio.channels.Channels.newOutputStream(channel), true);
                }
                // Do not write artifacts through untrusted workspace paths if
                // the platform lacks directory-relative, no-follow access.
                return new SafeOutput(java.io.OutputStream.nullOutputStream(), false);
            }
            try { Files.createDirectory(workspaceRoot.resolve(".aster")); }
            catch (java.nio.file.FileAlreadyExistsException ignored) { }
            try (var aster = root.newDirectoryStream(Path.of(".aster"), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                try (var ignored = aster.newDirectoryStream(Path.of("tool-output"), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    // Already present and anchored without following links.
                } catch (java.nio.file.NoSuchFileException missing) {
                    Path temporary = Files.createTempDirectory(workspaceRoot, ".aster-output-").getFileName();
                    try {
                        try { root.move(temporary, aster, Path.of("tool-output")); }
                        catch (java.nio.file.FileAlreadyExistsException raced) { /* another process created it */ }
                    } finally {
                        try { root.deleteDirectory(temporary); }
                        catch (java.nio.file.NoSuchFileException ignored) { }
                    }
                }
                try (var output = aster.newDirectoryStream(Path.of("tool-output"), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    var channel = output.newByteChannel(name, Set.of(java.nio.file.StandardOpenOption.CREATE_NEW,
                            java.nio.file.StandardOpenOption.WRITE, java.nio.file.LinkOption.NOFOLLOW_LINKS));
                    return new SafeOutput(java.nio.channels.Channels.newOutputStream(channel), true);
                }
            }
        }
    }

    private static Path outputFile(Path workspaceRoot, String workspaceId) {
        return workspaceRoot.resolve(".aster").resolve("tool-output").resolve(
                java.util.UUID.randomUUID() + "-" + (workspaceId == null ? "unknown" : workspaceId) + ".log");
    }

    /*
     * The bounded output remains in the tool result; the artifact path is only
     * a local retention reference and is never auto-injected into model context.
     */
    private void terminate(Process process) {
        sandbox.terminate(process);
        try { process.waitFor(2, TimeUnit.SECONDS); }
        catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
    }

    private static Path initializeRoot(Path value) {
        if (value == null) throw new IllegalArgumentException("workspace root must not be null");
        try {
            Files.createDirectories(value);
            return value.toRealPath();
        } catch (IOException exception) {
            throw new IllegalStateException("failed to initialize workspace root", exception);
        }
    }

    private static Set<String> normalizeCommands(Set<String> values) {
        if (values == null) return Set.of();
        Set<String> result = new LinkedHashSet<String>();
        for (String value : values) {
            if (value == null || value.isBlank()) continue;
            String command = value.trim();
            if (command.contains("/") || command.contains("\\") || !command.matches("[A-Za-z0-9._-]+")) {
                throw new IllegalArgumentException("invalid allowlisted command: " + command);
            }
            result.add(command);
        }
        return Set.copyOf(result);
    }

    private WorkspaceProfile profile() {
        if (workspaces == null) return fixedProfile;
        WorkspaceProfile profile = workspaces.current();
        WorkspaceMember member = workspaces.membership(profile.id());
        if (member == null || !member.canWrite()) {
            throw new IllegalStateException("current user cannot execute workspace processes");
        }
        return profile;
    }

    private void requireWorkspaceWriter() {
        if (workspaces == null) return;
        WorkspaceProfile profile = workspaces.current();
        WorkspaceMember member = workspaces.membership(profile.id());
        if (member == null || !member.canWrite()) {
            throw new IllegalStateException("current user cannot execute workspace processes");
        }
    }

    private static void validateTimeout(int value) {
        if (value < 1 || value > 3600) {
            throw new IllegalArgumentException("maxTimeoutSeconds must be between 1 and 3600");
        }
    }

    private static void validateBytes(long value) {
        if (value < 1 || value > 50_000_000) {
            throw new IllegalArgumentException("maxOutputBytes must be between 1 and 50000000");
        }
    }

    private static ObjectNode schema(ObjectMapper mapper) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("command").put("type", "string");
        properties.putObject("arguments").put("type", "array").putObject("items").put("type", "string");
        properties.putObject("timeoutSeconds").put("type", "integer").put("minimum", 1);
        schema.putArray("required").add("command");
        return schema;
    }

    @Override
    public void close() {
        readers.shutdownNow();
    }

    private record ProcessOutput(String text, boolean truncated, String artifactPath) {
    }

    private record SafeOutput(java.io.OutputStream stream, boolean persisted) implements AutoCloseable {
        @Override public void close() throws IOException { stream.close(); }
    }

    private static final class BoundedArtifactOutputStream extends java.io.OutputStream {
        private final long maxBytes;
        private final java.io.OutputStream output;
        private long written;
        private boolean truncated;

        private BoundedArtifactOutputStream(java.io.OutputStream output, long maxBytes) {
            this.maxBytes = maxBytes;
            this.output = output;
        }

        @Override
        public void write(int value) throws IOException {
            write(new byte[]{(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            int allowed = (int) Math.max(0, Math.min(length, maxBytes - written));
            if (allowed > 0) {
                output.write(bytes, offset, allowed);
                written += allowed;
            }
            if (allowed < length) truncated = true;
        }

        @Override
        public void close() throws IOException {
            output.close();
        }
    }
}
