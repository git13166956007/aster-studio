package io.github.git13166956007.aster.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.git13166956007.aster.security.ApiKeyInfo;
import io.github.git13166956007.aster.security.InMemoryApiKeyStore;
import io.github.git13166956007.aster.security.InMemoryAuditLogger;
import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.web.server.ResponseStatusException;

class AuthControllerTest {
    @AfterEach
    void tearDown() {
        SecurityContext.clear();
        TenantContext.clear();
    }

    @Test
    void createsListsAndRevokesApiKeysWithinTenant() {
        InMemoryApiKeyStore store = new InMemoryApiKeyStore();
        InMemoryAuditLogger audit = new InMemoryAuditLogger(100);
        AuthController controller = new AuthController(store, audit);

        SecurityContext.set(new Principal("admin-1", "tenant-a", Set.of("admin")));
        Map<String, Object> created = controller.createApiKey(
                new AuthController.CreateApiKeyRequest("alice", Set.of("user")));
        String rawKey = (String) created.get("apiKey");
        String keyHash = (String) created.get("keyHash");

        assertThat(rawKey).startsWith("aster_");
        assertThat(store.authenticate(rawKey)).isPresent();
        assertThat(controller.listApiKeys()).hasSize(1);

        // Tenant B cannot see or revoke Tenant A's key.
        SecurityContext.set(new Principal("admin-2", "tenant-b", Set.of("admin")));
        assertThat(controller.listApiKeys()).isEmpty();
        assertThatThrownBy(() -> controller.revokeApiKey(keyHash))
                .isInstanceOf(ResponseStatusException.class);

        // Tenant A revokes its own key.
        SecurityContext.set(new Principal("admin-1", "tenant-a", Set.of("admin")));
        controller.revokeApiKey(keyHash);
        assertThat(store.authenticate(rawKey)).isEmpty();
        List<ApiKeyInfo> listed = controller.listApiKeys();
        assertThat(listed).hasSize(1);
        assertThat(listed.get(0).enabled()).isFalse();
    }

    @Test
    void forbidsNonAdminFromManagingApiKeys() {
        AuthController controller = new AuthController(new InMemoryApiKeyStore(), new InMemoryAuditLogger(100));
        SecurityContext.set(new Principal("user-1", "tenant-a", Set.of("user")));

        assertThat(controller.me()).containsEntry("authenticated", true).containsEntry("userId", "user-1");
        assertThatThrownBy(controller::listApiKeys).isInstanceOf(ResponseStatusException.class);
        assertThatThrownBy(() -> controller.createApiKey(new AuthController.CreateApiKeyRequest("bob", Set.of("user"))))
                .isInstanceOf(ResponseStatusException.class);
    }
}
