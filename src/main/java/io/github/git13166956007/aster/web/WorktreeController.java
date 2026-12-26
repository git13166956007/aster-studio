package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.workspace.WorktreeService;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/workspaces/{workspaceId}/worktrees")
public final class WorktreeController {
    private final WorktreeService worktreeService;

    public WorktreeController(WorktreeService worktreeService) {
        this.worktreeService = worktreeService;
    }

    @GetMapping
    public List<WorktreeService.WorktreeInfo> list(@PathVariable String workspaceId) {
        try {
            return worktreeService.list(workspaceId);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @PostMapping
    public WorktreeService.WorktreeInfo create(@PathVariable String workspaceId,
                                               @RequestBody Map<String, String> body) {
        try {
            return worktreeService.create(workspaceId, body == null ? null : body.get("taskName"));
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, e.getMessage(), e);
        }
    }

    @GetMapping("/{name}/diff")
    public Map<String, String> diff(@PathVariable String workspaceId, @PathVariable String name) {
        try {
            return Map.of("name", name, "diff", worktreeService.diff(workspaceId, name));
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @DeleteMapping("/{name}")
    public void remove(@PathVariable String workspaceId, @PathVariable String name,
                       @RequestParam(defaultValue = "false") boolean deleteBranch) {
        try {
            worktreeService.remove(workspaceId, name, deleteBranch);
        } catch (Exception e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }
}
