package io.github.git13166956007.aster.skill;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import io.github.git13166956007.aster.security.TenantContext;

class SkillRegistryTest {
    @org.junit.jupiter.api.AfterEach void clearTenant() { TenantContext.clear(); }

    @Test
    void tenantsHaveSeparateSkillFilesAndEnabledStates() throws Exception {
        Path root = Files.createTempDirectory("aster-tenant-skills");
        var registry = new SkillRegistry(root.toString(), new InMemorySkillStateStore());
        TenantContext.set("tenant-A");
        registry.install("same", "Tenant A", "1", "", "private A", true);
        registry.setEnabled("same", false);
        TenantContext.set("tenant-B");
        assertEquals(null, registry.find("same"));
        registry.install("same", "Tenant B", "1", "", "private B", true);
        assertTrue(registry.find("same").enabled());
        TenantContext.set("tenant-A");
        assertEquals("private A", registry.find("same").content());
        assertFalse(registry.find("same").enabled());
        assertEquals("builtin", registry.find("create_skill").source());
        assertThrows(IllegalArgumentException.class, () -> registry.remove("create_skill"));
    }

    @Test
    void workspaceSkillsAreIsolatedByWorkspaceAndTenant() throws Exception {
        var registry = new SkillRegistry(Files.createTempDirectory("aster-workspace-skills").toString());
        TenantContext.set("a");
        registry.installWorkspace("ws-1", "plan", "One", "1", "", "one workspace", true);
        registry.installWorkspace("ws-2", "plan", "Two", "1", "", "another workspace", true);
        assertEquals("workspace:plan", registry.listWorkspace("ws-1").get(0).id());
        assertTrue(registry.systemPrompt(null, "ws-1").contains("one workspace"));
        assertFalse(registry.systemPrompt(null, "ws-1").contains("another workspace"));
        registry.enableWorkspace("ws-1", "plan", false);
        assertFalse(registry.listWorkspace("ws-1").get(0).enabled());
        assertTrue(registry.listWorkspace("ws-2").get(0).enabled());
        TenantContext.set("b");
        assertTrue(registry.listWorkspace("ws-1").isEmpty());
    }

    @Test
    void resourcesArePagedAndTraversalAndLinksAreRejected() throws Exception {
        Path root = Files.createTempDirectory("aster-skill-resources").toRealPath();
        var registry = new SkillRegistry(root.toString());
        byte[] zip = zip(java.util.Map.of("SKILL.md", "instructions",
                "references/info.md", "abcdefgh", "scripts/run.sh", "echo safely"));
        registry.installArchive("sample", zip);
        var first = registry.readResource("sample", "references/info.md", 0, 3);
        assertEquals("abc", first.text());
        assertTrue(first.hasMore());
        assertEquals("def", registry.readResource("sample", "references/info.md", first.nextOffset(), 3).text());
        assertThrows(IllegalArgumentException.class, () -> registry.readResource("sample", "../SKILL.md", 0, 3));
        Path outside = Files.createTempFile("aster-skill-outside", ".txt");
        Files.createSymbolicLink(root.resolve("sample/references/link"), outside);
        assertThrows(IllegalArgumentException.class, () -> registry.readResource("sample", "references/link", 0, 3));
        Files.writeString(root.resolve("sample/references/unicode.md"), "中文abc");
        var unicode = registry.readResource("sample", "references/unicode.md", 0, 4);
        assertEquals("中", unicode.text());
        assertEquals("文", registry.readResource("sample", "references/unicode.md", unicode.nextOffset(), 3).text());
        Path fifo = root.resolve("sample/references/pipe");
        Process mkfifo = new ProcessBuilder("mkfifo", fifo.toString()).start();
        assertEquals(0, mkfifo.waitFor());
        assertThrows(java.io.IOException.class, () -> SkillResourceReader.read(root, "sample/references/pipe", 0, 10));
    }

    @Test
    void workspaceStateSurvivesMariaDbRegistryRecreation() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        org.junit.jupiter.api.Assumptions.assumeTrue(url != null && !url.isBlank());
        Path root = Files.createTempDirectory("aster-workspace-db");
        var state = new MariaDbSkillStateStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        TenantContext.set("skill-test-" + java.util.UUID.randomUUID());
        var first = new SkillRegistry(root.toString(), state);
        first.installWorkspace("one", "sample", "Sample", "1", "", "example", true);
        first.enableWorkspace("one", "sample", false);
        var second = new SkillRegistry(root.toString(), state);
        assertFalse(second.listWorkspace("one").get(0).enabled());
        assertTrue(second.listWorkspace("two").isEmpty());
    }

    @Test
    void importsValidatedArchiveDisabledWithoutOverwritingExistingSkills() throws Exception {
        Path root = Files.createTempDirectory("aster-archive-skills");
        var registry = new SkillRegistry(root.toString());
        byte[] zip = zip(java.util.Map.of("package/SKILL.md", "---\nname: Test\n---\n\nSafe instructions",
                "package/scripts/demo.sh", "echo demo"));
        assertTrue(registry.previewArchive(zip).containsScripts());
        var skill = registry.installArchive("example-zip", zip);
        assertFalse(skill.enabled());
        assertTrue(skill.resources().contains("scripts/demo.sh"));
        assertThrows(IllegalArgumentException.class, () -> registry.installArchive("example-zip", zip));
        assertThrows(IllegalArgumentException.class,
                () -> registry.installArchive("evil", zip(java.util.Map.of("../outside", "bad", "SKILL.md", "x"))));
        assertFalse(Files.exists(root.getParent().resolve("outside")));
        assertThrows(IllegalArgumentException.class, () -> registry.previewArchive(new byte[]{1, 2, 3}));
    }

    private byte[] zip(java.util.Map<String, String> files) throws Exception {
        var output = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(output)) {
            for (var entry : files.entrySet()) {
                zip.putNextEntry(new java.util.zip.ZipEntry(entry.getKey()));
                zip.write(entry.getValue().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zip.closeEntry();
            }
        }
        return output.toByteArray();
    }
    @Test
    void enabledStateSurvivesRefreshAndRegistryRecreation() throws Exception {
        Path root = Files.createTempDirectory("aster-skills");
        Path skill = Files.createDirectories(root.resolve("writer"));
        Files.writeString(skill.resolve("SKILL.md"), "---\nname: Writer\nenabled: true\n---\n\nBe clear.");
        InMemorySkillStateStore store = new InMemorySkillStateStore();

        SkillRegistry first = new SkillRegistry(root.toString(), store);
        first.setEnabled("writer", false);
        first.refresh();
        assertFalse(first.find("writer").enabled());

        SkillRegistry second = new SkillRegistry(root.toString(), store);
        assertFalse(second.find("writer").enabled());
    }

    @Test
    void installsUpdatesAndRemovesSkillPackages() throws Exception {
        Path root = Files.createTempDirectory("aster-managed-skills");
        InMemorySkillStateStore store = new InMemorySkillStateStore();
        SkillRegistry registry = new SkillRegistry(root.toString(), store);

        SkillInfo created = registry.install("research", "Research", "1.2.0", "Research tasks",
                "Use primary sources.", true);
        assertEquals("1.2.0", created.version());
        assertEquals("Use primary sources.", created.content());
        assertEquals("research", created.id());
        registry.setEnabled("research", false);

        SkillInfo updated = registry.install("research", "Research", "1.3.0", "Updated",
                "Verify every claim.", null);
        assertEquals("1.3.0", updated.version());
        assertEquals("Verify every claim.", updated.content());
        assertTrue(Files.exists(root.resolve("research/SKILL.md")));

        assertTrue(registry.remove("research"));
        assertFalse(Files.exists(root.resolve("research")));
        assertFalse(registry.remove("research"));

        SkillInfo reinstalled = registry.install("research", "Research", "1.4.0", "Fresh",
                "Use the updated instructions.", true);
        assertTrue(reinstalled.enabled());
    }

    @Test
    void rejectsUnsafeSkillIdsAndMetadata() throws Exception {
        SkillRegistry registry = new SkillRegistry(Files.createTempDirectory("aster-managed-skills").toString());
        assertThrows(IllegalArgumentException.class,
                () -> registry.install("../outside", null, null, null, "content", true));
        assertThrows(IllegalArgumentException.class,
                () -> registry.install("valid", "bad\nname", null, null, "content", true));
    }
}
