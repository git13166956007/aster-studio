package io.github.git13166956007.aster.web;

import io.github.git13166956007.aster.security.ApiKeyInfo;
import io.github.git13166956007.aster.security.ApiKeyStore;
import io.github.git13166956007.aster.security.AuditLogger;
import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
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

/** Current principal inspection and tenant-scoped API key management. */
@RestController
@RequestMapping("/api/v1/auth")
public final class AuthController {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final ApiKeyStore apiKeyStore;
    private final AuditLogger auditLogger;

    public AuthController(ApiKeyStore apiKeyStore, AuditLogger auditLogger) {
        this.apiKeyStore = apiKeyStore;
        this.auditLogger = auditLogger;
    }

    @GetMapping("/me")
    public Map<String, Object> me() {
        Principal principal = SecurityContext.get();
        Map<String, Object> result = new LinkedHashMap<>();
        if (principal == null) {
            result.put("authenticated", false);
            result.put("userId", "anonymous");
            result.put("tenantId", TenantContext.get());
            result.put("roles", List.of());
            result.put("isAdmin", false);
            result.put("isWorkspaceAdmin", false);
            result.put("isAuditor", false);
            result.put("isSuperAdmin", false);
            return result;
        }
        result.put("authenticated", !"anonymous".equals(principal.userId()));
        result.put("userId", principal.userId());
        result.put("tenantId", principal.tenantId());
        result.put("roles", principal.roles().stream().sorted().toList());
        result.put("isAdmin", principal.isAdmin());
        result.put("isWorkspaceAdmin", principal.isWorkspaceAdmin());
        result.put("isAuditor", principal.isAuditor());
        result.put("isSuperAdmin", principal.isSuperAdmin());
        return result;
    }

    @GetMapping("/users")
    public List<Map<String, Object>> listUsers() {
        requireAdmin();
        String tenantId = TenantContext.get();
        Map<String, Set<String>> rolesByUser = new LinkedHashMap<>();
        for (ApiKeyInfo info : apiKeyStore.listByTenant(tenantId)) {
            if (info.userId() == null || info.userId().isBlank()) continue;
            rolesByUser.computeIfAbsent(info.userId(), k -> new LinkedHashSet<>());
            if (info.roles() != null) {
                rolesByUser.get(info.userId()).addAll(info.roles());
            }
        }
        List<Map<String, Object>> users = new java.util.ArrayList<>();
        for (var entry : rolesByUser.entrySet()) {
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("userId", entry.getKey());
            row.put("tenantId", tenantId);
            row.put("roles", entry.getValue().stream().sorted().toList());
            users.add(row);
        }
        return users;
    }

    @GetMapping("/api-keys")
    public List<ApiKeyInfo> listApiKeys() {
        requireAdmin();
        return apiKeyStore.listByTenant(TenantContext.get());
    }

    @PostMapping("/api-keys")
    public Map<String, Object> createApiKey(@RequestBody CreateApiKeyRequest request) {
        Principal actor = requireAdmin();
        if (request == null || request.userId() == null || request.userId().isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId is required");
        }
        String userId = request.userId().trim();
        if (userId.length() > 128) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "userId must not exceed 128 characters");
        }
        Set<String> roles = new LinkedHashSet<>();
        if (request.roles() != null && !request.roles().isEmpty()) {
            for (String role : request.roles()) {
                if (role != null && !role.isBlank()) roles.add(role.trim());
            }
        }
        if (roles.isEmpty()) roles.add("user");

        String tenantId = TenantContext.get();
        String rawKey = generateApiKey();
        String keyHash = ApiKeyStore.sha256(rawKey);
        Principal target = new Principal(userId, tenantId, Set.copyOf(roles));
        apiKeyStore.register(rawKey, target);
        auditLogger.logAllowed(actor, "API_KEY_CREATE", "api_key", keyHash.substring(0, 12),
                "userId=" + userId + ",roles=" + roles);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("apiKey", rawKey);
        result.put("keyHash", keyHash);
        result.put("keyPreview", keyHash.substring(0, 12) + "...");
        result.put("userId", userId);
        result.put("tenantId", tenantId);
        result.put("roles", roles.stream().sorted().toList());
        return result;
    }

    @DeleteMapping("/api-keys/{keyHash}")
    public void revokeApiKey(@PathVariable String keyHash) {
        Principal actor = requireAdmin();
        if (keyHash == null || keyHash.isBlank()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "keyHash is required");
        }
        String tenantId = TenantContext.get();
        boolean revoked = apiKeyStore.revokeByHash(tenantId, keyHash.trim());
        if (!revoked) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "unknown api key: " + keyHash);
        }
        auditLogger.logAllowed(actor, "API_KEY_REVOKE", "api_key",
                keyHash.length() > 12 ? keyHash.substring(0, 12) : keyHash, "tenant=" + tenantId);
    }

    private Principal requireAdmin() {
        Principal principal = SecurityContext.get();
        if (principal != null && !principal.isAdmin()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "admin role required");
        }
        return principal;
    }

    private static String generateApiKey() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return "aster_" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public record CreateApiKeyRequest(String userId, Set<String> roles) {}
}
