package io.github.git13166956007.aster.maintenance;

import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.time.Duration;
import java.time.Instant;
import io.github.git13166956007.aster.context.ConversationStore;
import io.github.git13166956007.aster.attachment.AttachmentService;
import tools.jackson.databind.ObjectMapper;

/** Cleans old tool-output logs and attachment pairs by file age. */
public final class FileRetentionService {
    public Report cleanup(Path workspaceRoot, Path uploadRoot, Duration retention) throws Exception {
        return cleanup(workspaceRoot, uploadRoot, retention, null);
    }

    public Report cleanup(Path workspaceRoot, Path uploadRoot, Duration retention,
                          ConversationStore conversations) throws Exception {
        return cleanup(workspaceRoot == null ? java.util.List.of() : java.util.List.of(workspaceRoot),
                uploadRoot, retention, conversations);
    }

    public Report cleanup(java.util.List<Path> workspaceRoots, Path uploadRoot, Duration retention,
                          ConversationStore conversations) throws Exception {
        if (retention == null || retention.isZero() || retention.isNegative()) {
            throw new IllegalArgumentException("file retention must be positive");
        }
        Instant cutoff = Instant.now().minus(retention);
        long[] deleted = {0};
        for (Path workspaceRoot : workspaceRoots == null ? java.util.List.<Path>of() : workspaceRoots) {
            if (workspaceRoot == null || !Files.isDirectory(workspaceRoot)) continue;
            try (var opened = Files.newDirectoryStream(workspaceRoot)) {
                if (!(opened instanceof java.nio.file.SecureDirectoryStream<Path> root)) {
                    if (com.sun.jna.Platform.isMac()) {
                        deleted[0] += io.github.git13166956007.aster.tool.MacSafeDirectory.cleanupLogs(workspaceRoot, cutoff);
                    }
                    continue;
                }
                try (var aster = root.newDirectoryStream(Path.of(".aster"), java.nio.file.LinkOption.NOFOLLOW_LINKS);
                     var logs = aster.newDirectoryStream(Path.of("tool-output"), java.nio.file.LinkOption.NOFOLLOW_LINKS)) {
                    for (Path entry : logs) {
                        Path name = entry.getFileName();
                        if (!name.toString().matches("[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}-[A-Za-z0-9_-]+\\.log")) continue;
                        try {
                            var view = logs.getFileAttributeView(name,
                                    java.nio.file.attribute.BasicFileAttributeView.class,
                                    java.nio.file.LinkOption.NOFOLLOW_LINKS);
                            var attrs = view.readAttributes();
                            if (attrs.isRegularFile() && attrs.lastModifiedTime().toInstant().isBefore(cutoff)) {
                                logs.deleteFile(name);
                                deleted[0]++;
                            }
                        } catch (java.nio.file.NoSuchFileException ignored) { }
                    }
                } catch (java.nio.file.NoSuchFileException | java.nio.file.NotDirectoryException ignored) {
                    // Missing or non-directory log paths are not cleanup targets.
                }
            }
        }
        if (uploadRoot != null && Files.isDirectory(uploadRoot) && conversations != null) {
            String tenant = io.github.git13166956007.aster.security.TenantContext.get();
            String tenantDirectory;
            try {
                tenantDirectory = java.util.HexFormat.of().formatHex(
                        java.security.MessageDigest.getInstance("SHA-256")
                                .digest(tenant.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            } catch (Exception exception) {
                throw new IllegalStateException(exception);
            }
            Path scopedUploadRoot = uploadRoot.resolve(tenantDirectory);
            if (!Files.isDirectory(scopedUploadRoot)) return new Report(deleted[0], cutoff);
            java.util.List<Path> candidates = new java.util.ArrayList<Path>();
            Files.walkFileTree(scopedUploadRoot, new SimpleFileVisitor<Path>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                    candidates.add(file);
                    return FileVisitResult.CONTINUE;
                }
            });
            for (Path file : candidates) {
                String name = file.getFileName().toString();
                if (!name.endsWith(".json")) continue;
                try {
                    if (!Files.getLastModifiedTime(file).toInstant().isBefore(cutoff)) continue;
                    var stored = new ObjectMapper().readValue(file.toFile(), AttachmentService.StoredAttachment.class);
                    if (conversations.exists(stored.conversationId())) continue;
                    String base = name.substring(0, name.lastIndexOf('.'));
                    if (Files.deleteIfExists(file.resolveSibling(base + ".bin"))) deleted[0]++;
                    if (Files.deleteIfExists(file.resolveSibling(base + ".json"))) deleted[0]++;
                } catch (java.nio.file.NoSuchFileException ignored) {
                    // The sibling pass already removed this attachment pair.
                }
            }
        }
        return new Report(deleted[0], cutoff);
    }

    public record Report(long deletedFiles, Instant cutoff) {
    }
}
