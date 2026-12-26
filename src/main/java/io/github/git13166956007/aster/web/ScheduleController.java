package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.schedule.ScheduledJob;
import io.github.git13166956007.aster.schedule.ScheduledJobService;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/schedules")
public final class ScheduleController {
    private final ScheduledJobService service;

    public ScheduleController(ScheduledJobService service) {
        this.service = service;
    }

    @GetMapping
    public List<ScheduledJob> list() {
        return service.list();
    }

    @PostMapping
    public ScheduledJob create(@RequestBody ScheduleRequest req) {
        if (req == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "request is required");
        try {
            return service.create(req.name(), req.prompt(), req.cronExpression(),
                    req.agentId(), req.modelId(), req.mode(), req.enabled() == null || req.enabled());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, e.getMessage(), e);
        }
    }

    @PatchMapping("/{id}")
    public ScheduledJob update(@PathVariable String id, @RequestBody ScheduleRequest req) {
        if (req == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "request is required");
        try {
            return service.update(id, req.name(), req.prompt(), req.cronExpression(),
                    req.agentId(), req.modelId(), req.mode(), req.enabled());
        } catch (IllegalArgumentException e) {
            HttpStatus status = e.getMessage() != null && e.getMessage().startsWith("unknown schedule:")
                    ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST;
            throw new ResponseStatusException(status, e.getMessage(), e);
        }
    }

    @DeleteMapping("/{id}")
    public void delete(@PathVariable String id) {
        if (!service.delete(id)) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown schedule: " + id);
        }
    }

    @PostMapping("/{id}/run")
    public ScheduledJob runNow(@PathVariable String id) {
        try {
            return service.triggerNow(id);
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, e.getMessage(), e);
        }
    }

    public record ScheduleRequest(String name, String prompt, String cronExpression,
                                  String agentId, String modelId, String mode, Boolean enabled) {}
}
