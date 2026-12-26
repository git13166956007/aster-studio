package io.github.git13166956007.aster.context;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProjectRulesLoaderTest {

    @Test
    void returnsEmptyWhenNoRulesExist(@TempDir Path tempDir) {
        assertThat(ProjectRulesLoader.load(tempDir)).isEmpty();
    }

    @Test
    void loadsRootAndScopedRuleFilesInOrder(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("ASTER.md"), "Always verify tests.", StandardCharsets.UTF_8);
        Files.writeString(tempDir.resolve("AGENTS.md"), "Keep diffs minimal.", StandardCharsets.UTF_8);
        Path rulesDir = tempDir.resolve(".aster").resolve("rules");
        Files.createDirectories(rulesDir);
        Files.writeString(rulesDir.resolve("b-security.md"), "Never commit secrets.", StandardCharsets.UTF_8);
        Files.writeString(rulesDir.resolve("a-style.md"), "Use Java 17.", StandardCharsets.UTF_8);

        String loaded = ProjectRulesLoader.load(tempDir);

        assertThat(loaded).contains("Project rules (auto-loaded from workspace):");
        assertThat(loaded.indexOf("### ASTER.md")).isLessThan(loaded.indexOf("### AGENTS.md"));
        assertThat(loaded.indexOf("### AGENTS.md")).isLessThan(loaded.indexOf("### .aster/rules/a-style.md"));
        assertThat(loaded.indexOf("### .aster/rules/a-style.md")).isLessThan(loaded.indexOf("### .aster/rules/b-security.md"));
    }

    @Test
    void respectsMaxTotalBytesLimit(@TempDir Path tempDir) throws Exception {
        String huge = "x".repeat(ProjectRulesLoader.MAX_TOTAL_BYTES + 2000);
        Files.writeString(tempDir.resolve("AGENTS.md"), huge, StandardCharsets.UTF_8);

        String loaded = ProjectRulesLoader.load(tempDir);

        assertThat(loaded).contains("...[truncated]");
        assertThat(loaded.length()).isLessThan(huge.length());
    }

    @Test
    void parsesFrontmatterScopesAndStripsHeader(@TempDir Path tempDir) throws Exception {
        Path rulesDir = tempDir.resolve(".aster").resolve("rules");
        Files.createDirectories(rulesDir);
        Files.writeString(rulesDir.resolve("frontend.md"), """
                ---
                globs: "frontend-react/**, *.tsx"
                ---
                Use Tailwind CSS tokens.
                """, StandardCharsets.UTF_8);

        var entries = ProjectRulesLoader.discover(tempDir);
        assertThat(entries).hasSize(1);
        assertThat(entries.get(0).path()).isEqualTo(".aster/rules/frontend.md");
        assertThat(entries.get(0).scope()).isEqualTo("frontend-react/**, *.tsx");
        assertThat(entries.get(0).content()).isEqualTo("Use Tailwind CSS tokens.");
        assertThat(ProjectRulesLoader.load(tempDir)).contains("(scope: frontend-react/**, *.tsx)");
    }
}
