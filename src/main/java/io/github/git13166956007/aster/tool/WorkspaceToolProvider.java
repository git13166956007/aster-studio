package io.github.git13166956007.aster.tool;

import io.github.git13166956007.aster.workspace.WorkspaceProfile;
import io.github.git13166956007.aster.workspace.WorkspaceMember;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import io.github.git13166956007.aster.maintenance.WorkspaceQuotaGuard;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.OpenOption;
import java.util.Set;
import java.util.List;
import java.util.Objects;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Sandboxed filesystem tools rooted at one configured workspace directory.
 */
public final class WorkspaceToolProvider {
    private static final String SOURCE = "workspace";
    private static final int MAX_LIST_ENTRIES = 1000;
    private final WorkspaceRegistry workspaces;
    private final WorkspaceProfile fixedProfile;
    private final ObjectMapper objectMapper;
    private final WorkspaceQuotaGuard quota;

    public WorkspaceToolProvider(Path root, long maxReadBytes, long maxWriteBytes,
                                 boolean writeEnabled, ObjectMapper objectMapper) {
        Path initialized = initializeRoot(root);
        validateBytes(maxReadBytes, "maxReadBytes");
        validateBytes(maxWriteBytes, "maxWriteBytes");
        this.workspaces = null;
        this.fixedProfile = new WorkspaceProfile("fixed", "Fixed workspace", initialized.toString(), true, true,
                writeEnabled, maxReadBytes, maxWriteBytes, 120, 1_000_000, java.util.Set.of());
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.quota = null;
    }

    public WorkspaceToolProvider(WorkspaceRegistry workspaces, ObjectMapper objectMapper) {
        this(workspaces, objectMapper, null);
    }

    public WorkspaceToolProvider(WorkspaceRegistry workspaces, ObjectMapper objectMapper,
                                 WorkspaceQuotaGuard quota) {
        this.workspaces = Objects.requireNonNull(workspaces, "workspaces");
        this.fixedProfile = null;
        this.objectMapper = Objects.requireNonNull(objectMapper, "objectMapper");
        this.quota = quota;
    }

    public void register(ToolRegistry tools) {
        Objects.requireNonNull(tools, "tools");
        tools.registerExternal(new ToolDefinition("workspace_list_files", "List files in the configured workspace.",
                listSchema(objectMapper)), this::listFiles, SOURCE, false);
        tools.registerExternal(new ToolDefinition("workspace_read_file", "Read a UTF-8 text file from the configured workspace.",
                fileSchema(objectMapper, "Read a workspace-relative file path.")), this::readFile, SOURCE, false);
        if (fixedProfile == null || fixedProfile.writeEnabled()) {
            tools.registerExternal(new ToolDefinition("workspace_write_file", "Write UTF-8 text to a file in the configured workspace.",
                    writeSchema(objectMapper)), this::writeFile, SOURCE, true);
        }
    }

    String listFiles(JsonNode arguments) throws Exception {
        JsonNode input = arguments == null ? objectMapper.createObjectNode() : arguments;
        WorkspaceProfile profile = profile();
        requireWorkspaceReader(profile);
        Path directory = resolveCandidate(profile, input.path("path").asText("."));
        boolean recursive = input.path("recursive").asBoolean(false);
        int limit = input.path("maxEntries").asInt(200);
        if (limit < 1 || limit > MAX_LIST_ENTRIES) {
            throw new IllegalArgumentException("maxEntries must be between 1 and " + MAX_LIST_ENTRIES);
        }

        Path workspaceRoot = root(profile).toRealPath();
        Path requested = root(profile).relativize(directory);
        try (var opened = Files.newDirectoryStream(workspaceRoot)) {
            if (!(opened instanceof java.nio.file.SecureDirectoryStream<Path> secureRoot)) {
                if (MacSafeFileChannel.supported()) {
                    return objectMapper.writeValueAsString(MacSafeDirectory.list(workspaceRoot, requested,
                            recursive, MAX_LIST_ENTRIES).stream().sorted().limit(limit).toList());
                }
                if (!requested.toString().isBlank() || recursive) {
                    throw new IllegalStateException("nested or recursive listing requires secure directory support");
                }
                java.util.List<String> entries = new java.util.ArrayList<>();
                for (Path path : opened) entries.add(path.getFileName().toString());
                return objectMapper.writeValueAsString(entries.stream().sorted().limit(limit).toList());
            }
            java.nio.file.SecureDirectoryStream<Path> current = secureRoot;
            java.util.List<java.nio.file.SecureDirectoryStream<Path>> parents = new java.util.ArrayList<>();
            try {
                if (!requested.toString().isBlank()) {
                    for (Path part : requested) {
                        current = current.newDirectoryStream(part, LinkOption.NOFOLLOW_LINKS);
                        parents.add(current);
                    }
                }
                java.util.List<String> entries = new java.util.ArrayList<>();
                collectEntries(current, requested, recursive, entries, MAX_LIST_ENTRIES);
                return objectMapper.writeValueAsString(entries.stream().sorted().limit(limit).toList());
            } finally {
                for (int i = parents.size() - 1; i >= 0; i--) parents.get(i).close();
            }
        }
    }

    private static void collectEntries(java.nio.file.SecureDirectoryStream<Path> directory, Path prefix,
                                       boolean recursive, List<String> result, int max) throws IOException {
        for (Path entry : directory) {
            if (result.size() >= max) return;
            Path name = entry.getFileName();
            Path relative = prefix.resolve(name);
            result.add(relative.toString().replace('\\', '/'));
            if (!recursive) continue;
            try {
                var attributes = directory.getFileAttributeView(name,
                        java.nio.file.attribute.BasicFileAttributeView.class, LinkOption.NOFOLLOW_LINKS)
                        .readAttributes();
                if (attributes.isDirectory()) {
                    try (var child = directory.newDirectoryStream(name, LinkOption.NOFOLLOW_LINKS)) {
                        collectEntries(child, relative, true, result, max);
                    }
                }
            } catch (java.nio.file.NoSuchFileException | java.nio.file.NotDirectoryException ignored) { }
        }
    }

    String readFile(JsonNode arguments) throws Exception {
        WorkspaceProfile profile = profile();
        requireWorkspaceReader(profile);
        Path file = resolveCandidate(profile, requiredPath(arguments));
        try (var channel = openWorkspaceChannel(profile, file, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS));
             var input = java.nio.channels.Channels.newInputStream(channel)) {
            byte[] bytes = input.readNBytes((int) profile.maxReadBytes() + 1);
            if (bytes.length > profile.maxReadBytes()) {
                throw new IllegalArgumentException("file exceeds maxReadBytes: " + profile.maxReadBytes());
            }
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }

    private String writeFile(JsonNode arguments) throws Exception {
        WorkspaceProfile profile = profile();
        requireWorkspaceWriter(profile);
        if (!profile.writeEnabled()) throw new IllegalStateException("workspace write tools are disabled");
        if (arguments == null || !arguments.isObject()) {
            throw new IllegalArgumentException("workspace_write_file arguments must be an object");
        }
        Path file = resolveCandidate(profile, requiredPath(arguments));
        String content = arguments.path("content").asText(null);
        if (content == null) throw new IllegalArgumentException("content is required");
        byte[] bytes = content.getBytes(StandardCharsets.UTF_8);
        if (quota != null) quota.assertAvailableFor(bytes.length);
        if (bytes.length > profile.maxWriteBytes()) {
            throw new IllegalArgumentException("content exceeds maxWriteBytes: " + profile.maxWriteBytes());
        }
        Set<OpenOption> options = Set.of(StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
        try (var output = openWorkspaceChannel(profile, file, options)) {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) output.write(buffer);
        }
        if (quota != null) quota.assertAvailableFor(0);
        ObjectNode result = objectMapper.createObjectNode();
        result.put("path", relative(profile, file));
        result.put("bytes", bytes.length);
        result.put("version", sha256(bytes));
        return objectMapper.writeValueAsString(result);
    }

    private void requireWorkspaceReader(WorkspaceProfile profile) {
        if (workspaces != null && workspaces.membership(profile.id()) == null) {
            throw new IllegalArgumentException("current user cannot read this workspace");
        }
    }

    java.nio.channels.SeekableByteChannel openWorkspaceChannel(WorkspaceProfile profile, Path file,
                                                                       Set<OpenOption> options) throws IOException {
        Path workspaceRoot = root(profile).toRealPath();
        Path relative = root(profile).relativize(file);
        if (relative.getNameCount() == 0 || relative.toString().isBlank()) {
            throw new IllegalArgumentException("workspace path must name a file");
        }
        try (var opened = Files.newDirectoryStream(workspaceRoot)) {
            if (!(opened instanceof java.nio.file.SecureDirectoryStream<Path> secureRoot)) {
                if (MacSafeFileChannel.supported()) {
                    try { return MacSafeFileChannel.open(workspaceRoot, relative, options); }
                    catch (java.nio.file.NoSuchFileException exception) { throw exception; }
                    catch (java.nio.file.FileSystemException exception) {
                        throw new IllegalArgumentException("workspace path is not a safe regular file", exception);
                    }
                }
                if (relative.getNameCount() != 1) {
                    throw new IllegalStateException("nested file access requires secure directory support");
                }
                try { return Files.newByteChannel(workspaceRoot.resolve(relative), options); }
                catch (java.nio.file.NoSuchFileException exception) { throw exception; }
                catch (java.nio.file.FileSystemException exception) {
                    throw new IllegalArgumentException("workspace path is not a safe regular file", exception);
                }
            }
            java.nio.file.SecureDirectoryStream<Path> parent = secureRoot;
            java.util.List<java.nio.file.SecureDirectoryStream<Path>> openedParents = new java.util.ArrayList<>();
            try {
                for (int i = 0; i < relative.getNameCount() - 1; i++) {
                    parent = parent.newDirectoryStream(relative.getName(i), LinkOption.NOFOLLOW_LINKS);
                    openedParents.add(parent);
                }
                return parent.newByteChannel(relative.getFileName(), options);
            } catch (java.nio.file.NoSuchFileException exception) {
                throw exception;
            } catch (java.nio.file.FileSystemException exception) {
                throw new IllegalArgumentException("workspace path is not a safe regular file", exception);
            } finally {
                for (int i = openedParents.size() - 1; i >= 0; i--) openedParents.get(i).close();
            }
        }
    }

    /** Stage a patch in the same anchored directory and replace only after checking its source. */
    void atomicReplace(WorkspaceProfile profile, Path file, byte[] expected, byte[] replacement) throws IOException {
        Path workspaceRoot = root(profile).toRealPath();
        Path relative = root(profile).relativize(file);
        try (var opened = Files.newDirectoryStream(workspaceRoot)) {
            if (!(opened instanceof java.nio.file.SecureDirectoryStream<Path> secureRoot)) {
                if (MacSafeFileChannel.supported()) {
                    MacSafeFileChannel.atomicReplace(workspaceRoot, relative, expected, replacement);
                    return;
                }
                throw new IOException("atomic patching requires secure directory support");
            }
            java.nio.file.SecureDirectoryStream<Path> parent = secureRoot;
            java.util.List<java.nio.file.SecureDirectoryStream<Path>> parents = new java.util.ArrayList<>();
            Path temporary = Path.of(".aster-patch-" + java.util.UUID.randomUUID());
            boolean created = false;
            try {
                for (int i = 0; i < relative.getNameCount() - 1; i++) {
                    parent = parent.newDirectoryStream(relative.getName(i), LinkOption.NOFOLLOW_LINKS);
                    parents.add(parent);
                }
                Path name = relative.getFileName();
                var attributes = parent.getFileAttributeView(name,
                        java.nio.file.attribute.PosixFileAttributeView.class, LinkOption.NOFOLLOW_LINKS).readAttributes();
                if (!attributes.isRegularFile()) throw new IOException("patch target is not a regular file");
                try (var output = parent.newByteChannel(temporary,
                        Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS),
                        java.nio.file.attribute.PosixFilePermissions.asFileAttribute(attributes.permissions()))) {
                    created = true;
                    ByteBuffer data = ByteBuffer.wrap(replacement);
                    while (data.hasRemaining()) output.write(data);
                    if (output instanceof java.nio.channels.FileChannel channel) channel.force(true);
                }
                try (var input = parent.newByteChannel(name, Set.of(StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS))) {
                    if (input.size() != expected.length) throw new IOException("patch target changed during edit");
                    ByteBuffer data = ByteBuffer.allocate(expected.length + 1);
                    while (data.hasRemaining() && input.read(data) != -1) { }
                    if (!java.util.Arrays.equals(expected, java.util.Arrays.copyOf(data.array(), data.position())))
                        throw new IOException("patch target changed during edit");
                }
                parent.move(temporary, parent, name);
                created = false;
            } finally {
                if (created) try { parent.deleteFile(temporary); } catch (IOException ignored) { }
                for (int i = parents.size() - 1; i >= 0; i--) parents.get(i).close();
            }
        }
    }

    private Path resolveExisting(WorkspaceProfile profile, String value) throws IOException {
        Path candidate = resolveCandidate(profile, value);
        Path real = candidate.toRealPath();
        ensureInsideRoot(profile, real);
        return real;
    }

    private Path resolveForWrite(WorkspaceProfile profile, String value) throws IOException {
        Path candidate = resolveCandidate(profile, value);
        Path parent = candidate.getParent();
        if (parent == null || !Files.isDirectory(parent, LinkOption.NOFOLLOW_LINKS)) {
            throw new IllegalArgumentException("workspace file parent directory does not exist");
        }
        ensureInsideRoot(profile, parent.toRealPath());
        if (Files.exists(candidate, LinkOption.NOFOLLOW_LINKS)) {
            if (Files.isSymbolicLink(candidate)) throw new IllegalArgumentException("symbolic links are not allowed");
            ensureInsideRoot(profile, candidate.toRealPath());
        }
        return candidate;
    }

    private Path resolveCandidate(WorkspaceProfile profile, String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("workspace path must not be blank");
        Path path = Path.of(value);
        if (path.isAbsolute()) throw new IllegalArgumentException("absolute workspace paths are not allowed");
        Path candidate = root(profile).resolve(path).normalize();
        ensureInsideRoot(profile, candidate);
        return candidate;
    }

    private void ensureInsideRoot(WorkspaceProfile profile, Path path) {
        if (!path.startsWith(root(profile))) throw new IllegalArgumentException("workspace path escapes configured root");
    }

    private String relative(WorkspaceProfile profile, Path path) {
        return root(profile).relativize(path).toString().replace(path.getFileSystem().getSeparator().charAt(0), '/');
    }

    private WorkspaceProfile profile() {
        return workspaces == null ? fixedProfile : workspaces.current();
    }

    private void requireWorkspaceWriter(WorkspaceProfile profile) {
        if (workspaces == null) return;
        WorkspaceMember member = workspaces.membership(profile.id());
        if (member == null || !member.canWrite()) {
            throw new IllegalStateException("current user cannot write this workspace");
        }
    }

    private static String sha256(byte[] bytes) throws Exception {
        return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static Path root(WorkspaceProfile profile) {
        return Path.of(profile.directory());
    }

    private static void validateBytes(long value, String label) {
        if (value < 1 || value > 50_000_000) {
            throw new IllegalArgumentException(label + " must be between 1 and 50000000");
        }
    }

    private static String requiredPath(JsonNode arguments) {
        if (arguments == null || !arguments.isObject()) {
            throw new IllegalArgumentException("workspace file arguments must be an object");
        }
        String path = arguments.path("path").asText(null);
        if (path == null || path.isBlank()) throw new IllegalArgumentException("path is required");
        return path;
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

    private static ObjectNode listSchema(ObjectMapper mapper) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("path").put("type", "string").put("description", "Relative directory path; defaults to .");
        properties.putObject("recursive").put("type", "boolean");
        properties.putObject("maxEntries").put("type", "integer").put("minimum", 1).put("maximum", MAX_LIST_ENTRIES);
        return schema;
    }

    private static ObjectNode fileSchema(ObjectMapper mapper, String description) {
        ObjectNode schema = mapper.createObjectNode();
        schema.put("type", "object");
        ObjectNode properties = schema.putObject("properties");
        properties.putObject("path").put("type", "string").put("description", description);
        schema.putArray("required").add("path");
        return schema;
    }

    private static ObjectNode writeSchema(ObjectMapper mapper) {
        ObjectNode schema = fileSchema(mapper, "Relative file path to write.");
        ((ObjectNode) schema.get("properties")).putObject("content").put("type", "string");
        schema.putArray("required").add("path").add("content");
        return schema;
    }
}
