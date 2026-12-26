package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.model.DualModelRoutingConfig;
import io.github.git13166956007.aster.model.DualModelRoutingService;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/models/routing")
public final class ModelRoutingController {
    private final DualModelRoutingService routingService;

    public ModelRoutingController(DualModelRoutingService routingService) {
        this.routingService = routingService;
    }

    @GetMapping
    public DualModelRoutingConfig get() {
        return routingService.get();
    }

    @PutMapping
    public DualModelRoutingConfig update(@RequestBody DualModelRoutingConfig request) {
        return routingService.update(request == null ? DualModelRoutingConfig.disabled() : request);
    }
}
