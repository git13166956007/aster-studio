package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.core.AsterRuntime;
import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.SecurityContext;
import java.nio.file.Path;
import java.util.List;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1/plugins")
public final class PluginAdminController {
    private final AsterRuntime runtime;
    private final AuditLogger auditLogger;
    private final Path pluginDirectory;

    public PluginAdminController(AsterRuntime runtime, AuditLogger auditLogger, Environment environment) {
        this.runtime = runtime;
        this.auditLogger = auditLogger;
        this.pluginDirectory = Path.of(environment.getProperty("aster.plugins.directory", "plugins"));
    }

    @GetMapping
    public List<String> plugins() {
        return runtime.pluginIds();
    }

    @GetMapping("/details")
    public List<AsterRuntime.PluginInfo> pluginDetails() {
        return runtime.pluginInfo();
    }

    @PostMapping("/load")
    public List<String> loadPlugins() {
        try {
            runtime.loadPlugins(pluginDirectory);
            auditLogger.logAllowed(SecurityContext.get(), "PLUGIN_LOAD", "plugin", null, pluginDirectory.toString());
            return runtime.pluginIds();
        } catch (Exception exception) {
            auditLogger.logDenied(SecurityContext.get(), "PLUGIN_LOAD", "plugin", null, exception.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, exception.getMessage(), exception);
        }
    }

    @PostMapping("/reload")
    public List<String> reloadPlugins() {
        try {
            runtime.reloadPlugins(pluginDirectory);
            auditLogger.logAllowed(SecurityContext.get(), "PLUGIN_RELOAD", "plugin", null, pluginDirectory.toString());
            return runtime.pluginIds();
        } catch (Exception exception) {
            auditLogger.logDenied(SecurityContext.get(), "PLUGIN_RELOAD", "plugin", null, exception.getMessage());
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, exception.getMessage(), exception);
        }
    }

    @PostMapping("/unload")
    public List<String> unloadPlugins() {
        try {
            var result = runtime.unloadPlugins();
            auditLogger.logAllowed(SecurityContext.get(), "PLUGIN_UNLOAD", "plugin", null, "all dynamic plugins");
            return result;
        } catch (Exception exception) {
            auditLogger.logDenied(SecurityContext.get(), "PLUGIN_UNLOAD", "plugin", null, exception.getMessage());
            throw exception;
        }
    }
}
