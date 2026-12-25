package io.github.git13166956007.aster.skill;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SkillRegistry {
    private final Path directory;
    private final SkillLoader loader;
    private final SkillStateStore stateStore;
    private final boolean directDirectory;
    private final Map<String, SkillInfo> skills = new LinkedHashMap<String, SkillInfo>();

    public SkillRegistry(String configuredDirectory) {
        this(configuredDirectory, null);
    }

    public SkillRegistry(String configuredDirectory, SkillStateStore stateStore) {
        this(configuredDirectory, stateStore, false);
    }

    private SkillRegistry(String configuredDirectory, SkillStateStore stateStore, boolean directDirectory) {
        this.directory = configuredDirectory == null || configuredDirectory.isBlank()
                ? Paths.get("skills") : Paths.get(configuredDirectory);
        this.loader = new SkillLoader();
        this.stateStore = stateStore == null ? new InMemorySkillStateStore() : stateStore;
        this.directDirectory = directDirectory;
        refresh();
    }

    private SkillRegistry workspaceRegistry(String workspaceId) {
        if (workspaceId == null || workspaceId.isBlank()) throw new IllegalArgumentException("workspace is required");
        String key;
        try {
            key = java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
                    .digest(workspaceId.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException exception) { throw new IllegalStateException(exception); }
        String prefix = "workspace:" + key + ":";
        SkillStateStore scoped = new SkillStateStore() {
            public Map<String, Boolean> list() throws Exception {
                Map<String, Boolean> result = new LinkedHashMap<>();
                stateStore.list().forEach((id, enabled) -> {
                    if (id.startsWith(prefix)) result.put(id.substring(prefix.length()), enabled);
                });
                return result;
            }
            public void save(String id, boolean enabled) throws Exception { stateStore.save(prefix + id, enabled); }
            public void delete(String id) { stateStore.delete(prefix + id); }
        };
        Path root = tenantDirectory().resolve(".workspaces").resolve(key);
        verifyManagedPath(root);
        return new SkillRegistry(root.toString(), scoped, true);
    }

    private static SkillInfo workspaceView(SkillInfo skill) {
        return new SkillInfo("workspace:" + skill.id(), skill.name(), skill.version(), skill.description(),
                skill.enabled(), skill.content(), skill.resources(), "workspace");
    }

    public synchronized List<SkillInfo> listWorkspace(String workspaceId) {
        return workspaceRegistry(workspaceId).list().stream().filter(skill -> !"builtin".equals(skill.source()))
                .map(SkillRegistry::workspaceView).toList();
    }

    public synchronized SkillInfo installWorkspace(String workspaceId, String id, String name, String version,
                                                    String description, String content, Boolean enabled) throws IOException {
        return workspaceView(workspaceRegistry(workspaceId).install(id, name, version, description, content, enabled));
    }

    public synchronized SkillInfo importWorkspace(String workspaceId, String id, byte[] data) throws IOException {
        return workspaceView(workspaceRegistry(workspaceId).installArchive(id, data));
    }

    public synchronized SkillInfo enableWorkspace(String workspaceId, String id, boolean enabled) {
        if ("create_skill".equals(id)) throw new IllegalArgumentException("built-in skill is not a workspace skill");
        return workspaceView(workspaceRegistry(workspaceId).setEnabled(id, enabled));
    }

    public synchronized boolean removeWorkspace(String workspaceId, String id) throws IOException {
        return workspaceRegistry(workspaceId).remove(id);
    }

    public synchronized List<SkillInfo> list() {
        refresh();
        return new ArrayList<SkillInfo>(skills.values());
    }

    public synchronized SkillInfo find(String id) {
        refresh();
        return skills.get(id);
    }

    public synchronized void refresh() {
        skills.clear();
        Map<String, Boolean> persisted = persistedStates();
        SkillInfo builtin = new SkillInfo("create_skill", "Create Skill", "1.0.0",
                "Guide the user through creating and validating a reusable Skill.",
                persisted.getOrDefault("create_skill", true),
                "Only when the user explicitly asks to create a Skill: ask for its goal, intended users and examples. Draft a concise SKILL.md with name, description, "
                + "trigger conditions, safe steps, and validation. Present the draft for user review. "
                + "Do not execute scripts or install packages without explicit authorization. "
                + "Use the Skills page to save the approved draft; do not claim it was saved until confirmed.",
                List.of(), "builtin");
        skills.put(builtin.id(), builtin);
        Path tenantDirectory = tenantDirectory();
        if (!Files.isDirectory(tenantDirectory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        try (var paths = Files.list(tenantDirectory)) {
            paths.filter(path -> Files.isDirectory(path, java.nio.file.LinkOption.NOFOLLOW_LINKS))
                    .filter(path -> !Files.isSymbolicLink(path)).sorted().forEach(path -> {
                Path file = path.resolve("SKILL.md");
                if (!Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                        || "create_skill".equals(path.getFileName().toString())) return;
                try {
                    SkillInfo loaded = loader.load(file);
                    Boolean enabled = persisted.get(loaded.id());
                    skills.put(loaded.id(), enabled == null ? loaded : withEnabled(loaded, enabled));
                }
                catch (IOException ignored) { }
            });
        } catch (IOException ignored) {
            // A missing or unreadable skills directory behaves like an empty registry.
        }
    }

    public synchronized SkillInfo setEnabled(String id, boolean enabled) {
        refresh();
        SkillInfo current = require(id);
        SkillInfo updated = withEnabled(current, enabled);
        if (stateStore != null) {
            try {
                stateStore.save(id, enabled);
            } catch (Exception exception) {
                throw new IllegalStateException("failed to persist skill state", exception);
            }
        }
        skills.put(id, updated);
        return updated;
    }

    public synchronized SkillInfo install(String id, String name, String version, String description,
                                          String content, Boolean enabled) throws IOException {
        String normalizedId = normalizeId(id);
        if ("create_skill".equals(normalizedId)) throw new IllegalArgumentException("built-in skill is read-only");
        refresh();
        String normalizedContent = required(content, "content");
        if (normalizedContent.length() > 1_000_000) {
            throw new IllegalArgumentException("content must not exceed 1000000 characters");
        }
        Path root = tenantDirectory();
        Path skillDirectory = root.resolve(normalizedId).normalize();
        if (!root.equals(skillDirectory.getParent())) {
            throw new IllegalArgumentException("invalid skill id");
        }
        if (Files.exists(skillDirectory) && Files.isSymbolicLink(skillDirectory)) {
            throw new IllegalArgumentException("skill directory must not be a symbolic link");
        }
        verifyManagedPath(root);
        Files.createDirectories(root);
        Files.createDirectories(skillDirectory);
        Path skillFile = skillDirectory.resolve("SKILL.md");
        boolean nextEnabled = enabled == null
                ? skills.containsKey(normalizedId) ? skills.get(normalizedId).enabled() : true : enabled;
        String document = frontMatter(name, version, description, nextEnabled) + normalizedContent + "\n";
        Path temporary = Files.createTempFile(root, "." + normalizedId + ".", ".tmp");
        try {
            Files.writeString(temporary, document, StandardCharsets.UTF_8);
            try {
                Files.move(temporary, skillFile, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                        java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } catch (java.nio.file.AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, skillFile, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        refresh();
        return require(normalizedId);
    }

    public record ArchivePreview(List<String> files, boolean containsScripts, String instructions) { }
    public record ResourcePage(String base64, String text, long nextOffset, boolean hasMore, boolean truncated) { }

    public synchronized ResourcePage readResource(String id, String resource, long offset, int limit) throws IOException {
        String normalizedId = normalizeId(id);
        refresh();
        SkillInfo skill = require(normalizedId);
        if ("builtin".equals(skill.source()) || !skill.resources().contains(resource))
            throw new IllegalArgumentException("unknown skill resource");
        Path root = tenantDirectory();
        verifyManagedPath(root);
        var page = SkillResourceReader.read(root, normalizedId + "/" + resource, offset, limit);
        return new ResourcePage(page.base64(), page.text(), page.nextOffset(), page.hasMore(), page.truncated());
    }

    public synchronized ResourcePage readWorkspaceResource(String workspaceId, String id, String resource,
                                                            long offset, int limit) throws IOException {
        return workspaceRegistry(workspaceId).readResource(id, resource, offset, limit);
    }

    public synchronized ArchivePreview previewArchive(byte[] data) throws IOException {
        var archive = SkillArchive.parse(data);
        var files = archive.files().keySet().stream().sorted().toList();
        return new ArchivePreview(files, files.stream().anyMatch(path -> path.startsWith("scripts/")),
                new String(archive.files().get("SKILL.md"), StandardCharsets.UTF_8));
    }

    public synchronized SkillInfo installArchive(String id, byte[] data) throws IOException {
        String normalizedId = normalizeId(id);
        if ("create_skill".equals(normalizedId)) throw new IllegalArgumentException("built-in skill is read-only");
        var archive = SkillArchive.parse(data);
        Path root = tenantDirectory();
        verifyManagedPath(root);
        Files.createDirectories(root);
        Path destination = root.resolve(normalizedId);
        if (Files.exists(destination, java.nio.file.LinkOption.NOFOLLOW_LINKS))
            throw new IllegalArgumentException("skill ID already exists; choose another ID");
        Path staging = Files.createTempDirectory(root, ".skill-import-");
        Boolean oldEnabled = persistedStates().get(normalizedId);
        boolean committed = false;
        try {
            for (var entry : archive.files().entrySet()) {
                Path target = staging.resolve(entry.getKey()).normalize();
                if (!target.startsWith(staging)) throw new IllegalArgumentException("unsafe ZIP path");
                Files.createDirectories(target.getParent());
                Files.write(target, entry.getValue(), java.nio.file.StandardOpenOption.CREATE_NEW);
            }
            try { stateStore.save(normalizedId, false); }
            catch (Exception exception) { throw new IOException("failed to disable imported skill", exception); }
            try {
                Files.move(staging, destination);
                committed = true;
            } finally {
                if (!committed) {
                    try {
                        if (oldEnabled == null) stateStore.delete(normalizedId);
                        else stateStore.save(normalizedId, oldEnabled);
                    } catch (Exception exception) {
                        throw new IOException("failed to restore skill state", exception);
                    }
                }
            }
        } finally {
            if (Files.exists(staging, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                try (var paths = Files.walk(staging)) {
                    for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
                }
            }
        }
        refresh();
        return require(normalizedId);
    }

    public synchronized boolean remove(String id) throws IOException {
        String normalizedId = normalizeId(id);
        if ("create_skill".equals(normalizedId)) throw new IllegalArgumentException("built-in skill is read-only");
        Path skillDirectory = tenantDirectory().resolve(normalizedId).normalize();
        if (!Files.isDirectory(skillDirectory, java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        if (Files.isSymbolicLink(skillDirectory)) {
            throw new IllegalArgumentException("skill directory must not be a symbolic link");
        }
        try (var paths = Files.walk(skillDirectory)) {
            List<Path> all = paths.peek(path -> {
                if (Files.isSymbolicLink(path)) throw new IllegalArgumentException("skill resources must not contain symbolic links");
            }).sorted(Comparator.reverseOrder()).toList();
            for (Path path : all) Files.deleteIfExists(path);
        }
        skills.remove(normalizedId);
        if (stateStore != null) stateStore.delete(normalizedId);
        return true;
    }

    public synchronized String systemPrompt() {
        return systemPrompt(null);
    }

    public synchronized String systemPrompt(Set<String> allowedIds) {
        refresh();
        StringBuilder prompt = new StringBuilder("You are a helpful assistant. Use available tools when they are useful, then give a concise final answer.");
        for (SkillInfo skill : skills.values()) {
            if (!skill.enabled() || (allowedIds != null && !allowedIds.contains(skill.id()))) continue;
            prompt.append("\n\n## Skill: ").append(skill.name()).append("\n").append(skill.content());
            appendResources(prompt, skill);
        }
        return prompt.toString();
    }

    public synchronized String systemPrompt(Set<String> allowedIds, String workspaceId) {
        StringBuilder prompt = new StringBuilder(systemPrompt(allowedIds));
        if (workspaceId != null) {
            for (SkillInfo skill : listWorkspace(workspaceId)) {
                if (!skill.enabled() || (allowedIds != null && !allowedIds.contains(skill.id()))) continue;
                prompt.append("\n\n## Skill: ").append(skill.name()).append("\n").append(skill.content());
                appendResources(prompt, skill);
            }
        }
        return prompt.toString();
    }

    private static void appendResources(StringBuilder prompt, SkillInfo skill) {
        if (!skill.resources().isEmpty()) prompt.append("\nResources for skillId=")
                .append(skill.id()).append(": ").append(String.join(", ", skill.resources()))
                .append(". Read needed files with skill_read_resource; never execute scripts without authorization.");
    }

    public Path directory() {
        return directory;
    }

    private SkillInfo require(String id) {
        SkillInfo skill = skills.get(id);
        if (skill == null) throw new IllegalArgumentException("unknown skill: " + id);
        return skill;
    }

    private Map<String, Boolean> persistedStates() {
        if (stateStore == null) return Map.of();
        try {
            return stateStore.list();
        } catch (Exception exception) {
            throw new IllegalStateException("failed to load skill states", exception);
        }
    }

    private static SkillInfo withEnabled(SkillInfo skill, boolean enabled) {
        return new SkillInfo(skill.id(), skill.name(), skill.version(), skill.description(), enabled,
                skill.content(), skill.resources(), skill.source());
    }

    /** Legacy default-tenant packages remain in place; other tenants never share that directory. */
    private Path tenantDirectory() {
        Path root = directory.toAbsolutePath().normalize();
        if (directDirectory) return root;
        String tenant = io.github.git13166956007.aster.security.TenantContext.get();
        if ("default".equals(tenant)) return root;
        try {
            byte[] hash = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(tenant.getBytes(StandardCharsets.UTF_8));
            return root.resolve(".tenants").resolve(java.util.HexFormat.of().formatHex(hash));
        } catch (java.security.NoSuchAlgorithmException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private void verifyManagedPath(Path path) {
        Path configuredRoot = directory.toAbsolutePath().normalize();
        for (Path current = path; current != null && current.startsWith(configuredRoot); current = current.getParent()) {
            if (Files.isSymbolicLink(current)) throw new IllegalArgumentException("skill directory must not use symbolic links");
        }
    }

    private static String normalizeId(String value) {
        String normalized = required(value, "id");
        if (!normalized.matches("[A-Za-z0-9][A-Za-z0-9_-]{0,63}")) {
            throw new IllegalArgumentException("id must contain only letters, numbers, '_' or '-'");
        }
        return normalized;
    }

    private static String required(String value, String field) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    private static String singleLine(String value, String fallback) {
        String normalized = value == null || value.isBlank() ? fallback : value.trim();
        if (normalized.contains("\r") || normalized.contains("\n")) {
            throw new IllegalArgumentException("skill metadata must be single-line");
        }
        return normalized;
    }

    private static String frontMatter(String name, String version, String description, boolean enabled) {
        return "---\n"
                + "name: " + singleLine(name, "Skill") + "\n"
                + "version: " + singleLine(version, "0.1.0") + "\n"
                + "description: " + singleLine(description, "") + "\n"
                + "enabled: " + enabled + "\n"
                + "---\n\n";
    }
}
