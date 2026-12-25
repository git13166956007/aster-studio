package io.github.git13166956007.aster.skill;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.tool.ToolExecutionContext;
import io.github.git13166956007.aster.tool.ToolRegistry;
import io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.ObjectMapper;

class SkillToolProviderTest {
    @TempDir Path root;
    @AfterEach void clear() { SecurityContext.clear(); ToolExecutionContext.clear(); }

    @Test void readsOnlyEnabledSkillFromRunsAuthorizedWorkspace() throws Exception {
        var workspaces = new WorkspaceRegistry(new InMemoryWorkspaceStore(), root.toString(), 10000, 10000,
                true, 60, 10000, Set.of(), root.resolve("managed").toString());
        var registry = new SkillRegistry(root.resolve("skills").toString());
        SecurityContext.set(new Principal("alice", "tenant", Set.of()));
        var aliceWorkspace = workspaces.active();
        var bytes = new java.io.ByteArrayOutputStream();
        try (var zip = new java.util.zip.ZipOutputStream(bytes)) {
            zip.putNextEntry(new java.util.zip.ZipEntry("SKILL.md"));
            zip.write("instructions".getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
            zip.putNextEntry(new java.util.zip.ZipEntry("references/note.md"));
            zip.write("secret note".getBytes(StandardCharsets.UTF_8)); zip.closeEntry();
        }
        registry.importWorkspace(aliceWorkspace.id(), "alpha", bytes.toByteArray());
        var tools = new ToolRegistry(); var mapper = new ObjectMapper();
        new SkillToolProvider(registry, workspaces, mapper).register(tools);
        var args = mapper.createObjectNode().put("skillId", "workspace:alpha").put("path", "references/note.md");
        assertThrows(IllegalArgumentException.class, () -> tools.execute("skill_read_resource", args));
        registry.enableWorkspace(aliceWorkspace.id(), "alpha", true);
        assertTrue(tools.execute("skill_read_resource", args).contains("secret note"));
        SecurityContext.set(new Principal("bob", "tenant", Set.of()));
        workspaces.active();
        assertThrows(IllegalArgumentException.class, () -> tools.execute("skill_read_resource", args));
        ToolExecutionContext.set(new ToolExecutionContext.Context("run", "conv", "agent", "chat", aliceWorkspace.id()));
        assertThrows(IllegalArgumentException.class, () -> tools.execute("skill_read_resource", args));
    }
}
