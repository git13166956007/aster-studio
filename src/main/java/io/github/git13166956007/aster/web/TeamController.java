package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.team.TeamDefinition;
import io.github.git13166956007.aster.team.TeamMailbox;
import io.github.git13166956007.aster.team.TeamManager;
import io.github.git13166956007.aster.team.TeamTask;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/teams")
public final class TeamController {
    private final TeamManager teamManager;

    public TeamController(TeamManager teamManager) {
        this.teamManager = teamManager;
    }

    @PostMapping
    public TeamDefinition createTeam(@RequestBody TeamCreateRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "team name is required");
        }
        return teamManager.createTeam(
                request.name().trim(),
                request.description() == null ? "" : request.description(),
                request.goal() == null ? "" : request.goal(),
                request.memberProfileIds() == null ? List.of() : request.memberProfileIds(),
                request.allowedToolNames() == null ? Set.of() : request.allowedToolNames(),
                request.skillIds() == null ? Set.of() : request.skillIds(),
                request.maxConcurrentTasks() == null ? 4 : Math.max(1, Math.min(16, request.maxConcurrentTasks())));
    }

    @GetMapping
    public List<TeamDefinition> listTeams() {
        return teamManager.listAll();
    }

    @GetMapping("/{teamId}")
    public Map<String, Object> teamStatus(@PathVariable String teamId) {
        return teamManager.status(teamId);
    }

    @DeleteMapping("/{teamId}")
    public void deleteTeam(@PathVariable String teamId) {
        if (!teamManager.deleteTeam(teamId)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown team: " + teamId);
        }
    }

    @PostMapping("/{teamId}/tasks")
    public TeamTask createTeamTask(@PathVariable String teamId, @RequestBody TeamTaskRequest request) {
        if (request == null || request.title() == null || request.title().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "task title is required");
        }
        return teamManager.board(teamId).createTask(
                request.title().trim(),
                request.description() == null ? "" : request.description(),
                request.priority() == null ? 50 : Math.max(0, Math.min(100, request.priority())),
                request.dependsOnTaskId());
    }

    @GetMapping("/{teamId}/tasks")
    public List<TeamTask> listTeamTasks(@PathVariable String teamId) {
        return teamManager.board(teamId).allTasks();
    }

    @PostMapping("/{teamId}/tasks/claim")
    public Map<String, Object> claimTask(@PathVariable String teamId, @RequestBody Map<String, String> body) {
        String memberId = body.getOrDefault("memberId", "default-member");
        var claimed = teamManager.board(teamId).claimNext(memberId);
        if (claimed.isEmpty()) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "no claimable tasks available");
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("task", claimed.get());
        result.put("claimed", true);
        return result;
    }

    @PostMapping("/{teamId}/tasks/{taskId}/complete")
    public TeamTask completeTask(@PathVariable String teamId, @PathVariable String taskId,
                                 @RequestBody Map<String, String> body) {
        return teamManager.board(teamId).completeTask(taskId, body.getOrDefault("result", ""));
    }

    @PostMapping("/{teamId}/tasks/{taskId}/fail")
    public TeamTask failTask(@PathVariable String teamId, @PathVariable String taskId,
                             @RequestBody Map<String, String> body) {
        return teamManager.board(teamId).failTask(taskId, body.getOrDefault("reason", "unknown failure"));
    }

    @PostMapping("/{teamId}/messages")
    public Map<String, Object> sendTeamMessage(@PathVariable String teamId, @RequestBody Map<String, String> body) {
        String from = body.getOrDefault("from", "system");
        String to = body.getOrDefault("to", "team:" + teamId);
        String subject = body.getOrDefault("subject", "");
        String content = body.getOrDefault("content", "");
        teamManager.sendMessage(teamId, from, to, subject, content);
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("sent", true);
        result.put("to", to);
        return result;
    }

    @PostMapping("/{teamId}/messages/drain")
    public List<TeamMailbox.Message> drainMessages(@PathVariable String teamId,
                                                   @RequestBody Map<String, String> body) {
        String profileId = body.getOrDefault("profileId", "default-member");
        int max = Integer.parseInt(body.getOrDefault("max", "10"));
        return teamManager.drainMessages(teamId, profileId, Math.max(1, Math.min(100, max)));
    }

    public record TeamCreateRequest(String name, String description, String goal,
                                    List<String> memberProfileIds,
                                    Set<String> allowedToolNames,
                                    Set<String> skillIds,
                                    Integer maxConcurrentTasks) {}

    public record TeamTaskRequest(String title, String description, Integer priority,
                                  String dependsOnTaskId) {}
}
