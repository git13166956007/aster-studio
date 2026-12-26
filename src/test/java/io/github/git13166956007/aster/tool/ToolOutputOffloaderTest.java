package io.github.git13166956007.aster.tool;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ToolOutputOffloaderTest {

    @Test
    void leavesSmallOutputUntouched(@TempDir Path tempDir) {
        String small = "hello\nworld\n";
        assertThat(ToolOutputOffloader.offloadIfLarge("time_now", small, tempDir, "run-1"))
                .isEqualTo(small);
    }

    @Test
    void offloadsLargeLineCountAndPreservesHeadAndTail(@TempDir Path tempDir) throws Exception {
        String large = IntStream.rangeClosed(1, 400)
                .mapToObj(i -> "line-" + i)
                .collect(Collectors.joining("\n"));

        String preview = ToolOutputOffloader.offloadIfLarge("shell_exec", large, tempDir, "run-42");

        assertThat(preview).contains("line-1");
        assertThat(preview).contains("line-80");
        assertThat(preview).contains("line-400");
        assertThat(preview).contains("output truncated: 400 lines");
        assertThat(preview).doesNotContain("\nline-200\n");

        Path savedFile = Files.list(tempDir).findFirst().orElseThrow();
        assertThat(Files.readString(savedFile, StandardCharsets.UTF_8)).isEqualTo(large);
    }
}
