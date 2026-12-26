package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.checkpoint.CheckpointService;
import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import java.util.List;
import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/runs")
public final class CheckpointController {
    private final CheckpointService checkpointService;
    private final WorkspaceRegistry workspaces;
    private final AuditLogger auditLogger;

    public CheckpointController(CheckpointService checkpointService, WorkspaceRegistry workspaces,
                                AuditLogger auditLogger) {
        this.checkpointService = checkpointService;
        this.workspaces = workspaces;
        this.auditLogger = auditLogger;
    }

    @GetMapping("/{runId}/diff")
    public List<CheckpointService.FileDiffView> diff(@PathVariable String runId) {
        return checkpointService.diffForRun(runId);
    }

    @PostMapping("/{runId}/rewind")
    public Map<String, Object> rewind(@PathVariable String runId,
                                      @RequestParam(value = "path", required = false) String path) {
        if (path != null && !path.isBlank()) {
            return checkpointService.rewindFile(runId, path, workspaces, auditLogger);
        }
        return checkpointService.rewindRun(runId, workspaces, auditLogger);
    }
}
