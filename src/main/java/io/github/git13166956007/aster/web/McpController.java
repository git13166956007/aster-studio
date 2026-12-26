package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.mcp.McpClientManager;
import io.github.git13166956007.aster.mcp.McpHealth;
import io.github.git13166956007.aster.mcp.McpPromptInfo;
import io.github.git13166956007.aster.mcp.McpPromptResult;
import io.github.git13166956007.aster.mcp.McpResourceContent;
import io.github.git13166956007.aster.mcp.McpResourceInfo;
import io.github.git13166956007.aster.mcp.McpResourceSubscription;
import io.github.git13166956007.aster.mcp.McpResourceUpdate;
import io.github.git13166956007.aster.mcp.McpServerInfo;
import io.github.git13166956007.aster.mcp.McpServerRegistry;
import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.SecurityContext;
import java.util.List;
import java.util.Map;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/mcp")
public final class McpController {
    private final McpServerRegistry mcpServerRegistry;
    private final McpClientManager mcpClientManager;
    private final AuditLogger auditLogger;

    public McpController(McpServerRegistry mcpServerRegistry,
                         McpClientManager mcpClientManager,
                         AuditLogger auditLogger) {
        this.mcpServerRegistry = mcpServerRegistry;
        this.mcpClientManager = mcpClientManager;
        this.auditLogger = auditLogger;
    }

    @GetMapping("/servers")
    public List<McpServerInfo> mcpServers() {
        return mcpServerRegistry.list();
    }

    @PostMapping("/servers")
    public McpServerInfo createMcpServer(@RequestBody McpServerRequest request) {
        try {
            McpServerInfo created = mcpServerRegistry.create(request.name(), request.transport(), request.endpoint(),
                    request.command(), request.arguments(), request.credentialRef(), request.headers(), request.environment(),
                    request.approvalRequired());
            auditLogger.logAllowed(SecurityContext.get(), "MCP_SERVER_CREATE", "mcp_server", created.id(), request.name());
            return created;
        } catch (IllegalArgumentException exception) {
            auditLogger.logDenied(SecurityContext.get(), "MCP_SERVER_CREATE", "mcp_server", null, exception.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
    }

    @PatchMapping("/servers/{id}")
    public McpServerInfo updateMcpServer(@PathVariable String id, @RequestBody McpServerRequest request) {
        try {
            McpServerInfo current = mcpServerRegistry.find(id);
            if (current == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown MCP server: " + id);
            boolean wasConnected = "CONNECTED".equals(current.status());
            if (wasConnected) mcpClientManager.disconnect(id);
            McpServerInfo updated = mcpServerRegistry.update(id, request.name(), request.transport(), request.endpoint(),
                    request.command(), request.arguments(), request.enabled(), request.credentialRef(),
                    request.headers(), request.environment(), request.approvalRequired());
            return updated.enabled() && wasConnected ? mcpClientManager.connect(id) : updated;
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
    }

    @DeleteMapping("/servers/{id}")
    public void deleteMcpServer(@PathVariable String id) {
        if (mcpServerRegistry.find(id) == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown MCP server: " + id);
        }
        mcpClientManager.remove(id);
        auditLogger.logAllowed(SecurityContext.get(), "MCP_SERVER_DELETE", "mcp_server", id, null);
    }

    @GetMapping("/servers/{id}/resources")
    public List<McpResourceInfo> mcpResources(@PathVariable String id) {
        return mcpClientManager.resources(id);
    }

    @GetMapping("/servers/{id}/resources/read")
    public List<McpResourceContent> readMcpResource(@PathVariable String id, @RequestParam String uri) {
        return mcpClientManager.readResource(id, uri);
    }

    @PostMapping("/servers/{id}/resources/subscribe")
    public McpResourceSubscription subscribeMcpResource(@PathVariable String id,
                                                        @RequestBody ResourceSubscriptionRequest request) {
        if (request == null || request.uri() == null || request.uri().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "uri must not be blank");
        }
        return mcpClientManager.subscribeResource(id, request.uri());
    }

    @DeleteMapping("/servers/{id}/resources/subscribe")
    public McpResourceSubscription unsubscribeMcpResource(@PathVariable String id, @RequestParam String uri) {
        return mcpClientManager.unsubscribeResource(id, uri);
    }

    @GetMapping("/servers/{id}/resources/subscriptions")
    public List<String> mcpResourceSubscriptions(@PathVariable String id) {
        return mcpClientManager.subscriptions(id);
    }

    @GetMapping("/servers/{id}/resources/updates")
    public List<McpResourceUpdate> mcpResourceUpdates(@PathVariable String id) {
        return mcpClientManager.resourceUpdates(id);
    }

    @GetMapping("/servers/{id}/prompts")
    public List<McpPromptInfo> mcpPrompts(@PathVariable String id) {
        return mcpClientManager.prompts(id);
    }

    @PostMapping("/servers/{id}/prompts/{name}")
    public McpPromptResult getMcpPrompt(@PathVariable String id, @PathVariable String name,
                                        @RequestBody(required = false) Map<String, Object> arguments) {
        return mcpClientManager.getPrompt(id, name, arguments);
    }

    @PostMapping("/servers/{id}/connect")
    public McpServerInfo connectMcpServer(@PathVariable String id) {
        try {
            return mcpClientManager.connect(id);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, exception.getMessage(), exception);
        }
    }

    @PostMapping("/servers/{id}/refresh")
    public McpServerInfo refreshMcpServer(@PathVariable String id) {
        try {
            return mcpClientManager.refresh(id);
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, exception.getMessage(), exception);
        }
    }

    @PostMapping("/servers/{id}/disconnect")
    public McpServerInfo disconnectMcpServer(@PathVariable String id) {
        try {
            return mcpClientManager.disconnect(id);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
        }
    }

    @GetMapping("/servers/{id}/health")
    public McpHealth mcpHealth(@PathVariable String id) {
        try {
            return mcpClientManager.health(id);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
        }
    }

    public record McpServerRequest(String name, String transport, String endpoint, String command,
                                   List<String> arguments, Boolean enabled, String credentialRef,
                                   Map<String, String> headers, Map<String, String> environment,
                                   Boolean approvalRequired) {}

    public record ResourceSubscriptionRequest(String uri) {}
}
