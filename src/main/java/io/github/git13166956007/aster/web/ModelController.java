package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ChatModel;
import io.github.git13166956007.aster.agent.FailureMessage;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.model.ModelCatalogEntry;
import io.github.git13166956007.aster.model.ModelHealth;
import io.github.git13166956007.aster.model.ModelProfile;
import io.github.git13166956007.aster.model.ModelRegistry;
import io.github.git13166956007.aster.model.ModelUsage;
import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.SecurityContext;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@RestController
@RequestMapping("/api/v1/models")
public final class ModelController {
    private final ModelRegistry modelRegistry;
    private final ChatModel chatModel;
    private final ObjectMapper objectMapper;
    private final AuditLogger auditLogger;

    public ModelController(ModelRegistry modelRegistry,
                           ChatModel chatModel,
                           ObjectMapper objectMapper,
                           AuditLogger auditLogger) {
        this.modelRegistry = modelRegistry;
        this.chatModel = chatModel;
        this.objectMapper = objectMapper;
        this.auditLogger = auditLogger;
    }

    @GetMapping
    public List<ModelProfile> models() {
        return modelRegistry.list();
    }

    @GetMapping("/{id}")
    public ModelProfile model(@PathVariable String id) {
        ModelProfile profile = modelRegistry.find(id);
        if (profile == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown model: " + id);
        return profile;
    }

    @GetMapping("/providers")
    public List<String> modelProviders() {
        return modelRegistry.providerIds();
    }

    @PostMapping("/catalog")
    public List<ModelCatalogEntry> modelCatalog(@RequestBody ModelCatalogRequest request) {
        if (request == null) throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "catalog request must not be null");
        try {
            return modelRegistry.catalog(request.provider(), request.baseUrl(), request.apiKey(), request.proxyHost(),
                    request.proxyPort(), request.timeoutSeconds(), objectMapper);
        } catch (UnsupportedOperationException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, exception.getMessage(), exception);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, exception.getMessage(), exception);
        }
    }

    @PostMapping("/{id}/catalog")
    public List<ModelCatalogEntry> savedModelCatalog(@PathVariable String id,
                                                     @RequestBody(required = false) ModelCatalogKeyRequest request) {
        try {
            return modelRegistry.catalog(id, request == null ? null : request.apiKey(), objectMapper);
        } catch (UnsupportedOperationException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_IMPLEMENTED, exception.getMessage(), exception);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    exception.getMessage() != null && exception.getMessage().startsWith("unknown model:")
                            ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST,
                    exception.getMessage(), exception);
        } catch (Exception exception) {
            throw new ResponseStatusException(HttpStatus.BAD_GATEWAY, exception.getMessage(), exception);
        }
    }

    @PostMapping
    public ModelProfile createModel(@RequestBody ModelRequest request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "model profile must not be null");
        }
        try {
            return modelRegistry.create(request.name(), request.provider(), request.baseUrl(), request.model(),
                    request.apiKey(), request.proxyHost(), request.proxyPort(), request.enabled(), request.active(),
                    request.supportsTools(), request.supportsStreaming(), request.supportsVision(), request.contextWindow(),
                    request.temperature(), request.topP(), request.maxTokens(), request.frequencyPenalty(),
                    request.presencePenalty(), request.timeoutSeconds(), request.requestOptionsJson(), request.fallbackModelId(),
                    request.failoverPolicy(), request.inputPricePerMillionTokens(), request.outputPricePerMillionTokens());
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        }
    }

    @PatchMapping("/{id}")
    public ModelProfile updateModel(@PathVariable String id, @RequestBody JsonNode request) {
        if (request == null) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "model patch must not be null");
        }
        try {
            return modelRegistry.update(id, request);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(
                    exception.getMessage() != null && exception.getMessage().startsWith("unknown model:")
                            ? HttpStatus.NOT_FOUND : HttpStatus.BAD_REQUEST,
                    exception.getMessage(), exception);
        }
    }

    @PostMapping("/{id}/activate")
    public ModelProfile activateModel(@PathVariable String id) {
        try {
            return modelRegistry.activate(id);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
        }
    }

    @DeleteMapping("/{id}")
    public void deleteModel(@PathVariable String id) {
        try {
            if (!modelRegistry.delete(id)) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown model: " + id);
            auditLogger.logAllowed(SecurityContext.get(), "MODEL_DELETE", "model", id, null);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, exception.getMessage(), exception);
        } catch (IllegalStateException exception) {
            throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, exception.getMessage(), exception);
        }
    }

    @PostMapping("/{id}/test")
    public ModelTestResponse testModel(@PathVariable String id, @RequestBody(required = false) ModelTestRequest request) {
        try {
            ModelProfile profile = modelRegistry.find(id);
            if (profile == null) throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown model: " + id);
            String prompt = request == null || request.prompt() == null || request.prompt().isBlank()
                    ? "Reply with OK." : request.prompt().trim();
            ModelResponse response = chatModel.complete(
                    List.of(ChatMessage.system("You are a connectivity test."), ChatMessage.user(prompt)),
                    List.of(), request == null ? null : request.apiKey(), id);
            return new ModelTestResponse(id, true, "Model responded successfully", response.content());
        } catch (ResponseStatusException exception) {
            throw exception;
        } catch (Exception exception) {
            return new ModelTestResponse(id, false, FailureMessage.describe(exception), null);
        }
    }

    @GetMapping("/{id}/health")
    public ModelHealth modelHealth(@PathVariable String id) {
        try {
            return modelRegistry.health(id);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
        }
    }

    @GetMapping("/{id}/usage")
    public ModelUsage modelUsage(@PathVariable String id) {
        try {
            return modelRegistry.usage(id);
        } catch (IllegalArgumentException exception) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, exception.getMessage(), exception);
        }
    }

    public record ModelRequest(String name, String provider, String baseUrl, String model, String apiKey,
                               String proxyHost, Integer proxyPort, Boolean enabled, Boolean active,
                               Boolean supportsTools, Boolean supportsStreaming, Boolean supportsVision,
                               Integer contextWindow, Double temperature, Double topP, Integer maxTokens,
                               Double frequencyPenalty, Double presencePenalty, Integer timeoutSeconds,
                               String requestOptionsJson, String fallbackModelId, String failoverPolicy,
                               Double inputPricePerMillionTokens, Double outputPricePerMillionTokens) {}

    public record ModelCatalogRequest(String provider, String baseUrl, String apiKey, String proxyHost,
                                      Integer proxyPort, Integer timeoutSeconds) {}

    public record ModelCatalogKeyRequest(String apiKey) {}

    public record ModelTestRequest(String apiKey, String prompt) {}

    public record ModelTestResponse(String modelId, boolean ok, String message, String content) {}
}
