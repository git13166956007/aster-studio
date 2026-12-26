package io.github.git13166956007.aster.maintenance;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import io.github.git13166956007.aster.attachment.AttachmentService;
import io.github.git13166956007.aster.context.ConversationStore;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileRetentionServiceTest {
    @TempDir
    Path root;

    @Test
    void removesOnlyOldToolOutputAndAttachmentPairs() throws Exception {
        Path output = root.resolve(".aster/tool-output/00000000-0000-0000-0000-000000000001-default.log");
        Files.createDirectories(output.getParent());
        Files.writeString(output, "old");
        Files.setLastModifiedTime(output, java.nio.file.attribute.FileTime.fromMillis(0));
        String tenantHash = java.util.HexFormat.of().formatHex(
                java.security.MessageDigest.getInstance("SHA-256")
                        .digest("default".getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        Path upload = root.resolve("uploads").resolve(tenantHash).resolve("abc.bin");
        Files.createDirectories(upload.getParent());
        Files.writeString(upload, "binary");
        Files.writeString(upload.resolveSibling("abc.json"), "{}");
        Files.setLastModifiedTime(upload, java.nio.file.attribute.FileTime.fromMillis(0));
        Files.setLastModifiedTime(upload.resolveSibling("abc.json"), java.nio.file.attribute.FileTime.fromMillis(0));
        Path fresh = root.resolve(".aster/tool-output/00000000-0000-0000-0000-000000000002-default.log");
        Files.writeString(fresh, "fresh");
        Path nested = root.resolve("module/.aster/tool-output/00000000-0000-0000-0000-000000000003-default.log");
        Files.createDirectories(nested.getParent());
        Files.writeString(nested, "project fixture");
        Files.setLastModifiedTime(nested, java.nio.file.attribute.FileTime.fromMillis(0));
        Path unrelated = output.resolveSibling("important.txt");
        Files.writeString(unrelated, "keep");
        Files.setLastModifiedTime(unrelated, java.nio.file.attribute.FileTime.fromMillis(0));

        Files.writeString(upload.resolveSibling("abc.json"),
                new tools.jackson.databind.ObjectMapper().writeValueAsString(
                        new AttachmentService.StoredAttachment("conversation-old",
                                new io.github.git13166956007.aster.attachment.ChatAttachment(
                                        "abc", "abc.bin", "text/plain", 6))));
        Files.setLastModifiedTime(upload.resolveSibling("abc.json"),
                java.nio.file.attribute.FileTime.fromMillis(0));
        ConversationStore conversations = new ConversationStore() {
            @Override public String open(String id, String title) { return id; }
            @Override public List<io.github.git13166956007.aster.agent.ChatMessage> load(String id, int limit) {
                return List.of();
            }
            @Override public void append(String id, io.github.git13166956007.aster.agent.ChatMessage message) { }
            @Override public boolean exists(String id) { return false; }
        };
        var report = new FileRetentionService().cleanup(root, root.resolve("uploads"),
                Duration.ofDays(1), conversations);

        assertTrue(report.deletedFiles() >= 2);
        try (var stream = Files.newDirectoryStream(root)) {
            if (stream instanceof java.nio.file.SecureDirectoryStream<?> || com.sun.jna.Platform.isMac()) assertFalse(Files.exists(output));
            else assertTrue(Files.exists(output));
        }
        assertFalse(Files.exists(upload) || Files.isSymbolicLink(upload));
        assertTrue(Files.exists(fresh));
        assertTrue(Files.exists(nested));
        assertTrue(Files.exists(unrelated));
    }

    @Test
    void neverCleansThroughAWorkspaceDirectorySymlink(@TempDir Path outside) throws Exception {
        Path logs = outside.resolve("tool-output");
        Files.createDirectories(logs);
        Path secret = logs.resolve("00000000-0000-0000-0000-000000000001-default.log");
        Files.writeString(secret, "outside");
        Files.setLastModifiedTime(secret, java.nio.file.attribute.FileTime.fromMillis(0));
        Files.createSymbolicLink(root.resolve(".aster"), outside);
        new FileRetentionService().cleanup(root, null, Duration.ofDays(1));
        assertTrue(Files.exists(secret));
    }
}
