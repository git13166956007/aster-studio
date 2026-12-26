package io.github.git13166956007.aster.security;

import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/** In-memory API key store for non-persistent mode and testing. */
public final class InMemoryApiKeyStore implements ApiKeyStore {
    private final Map<String, Principal> keys = new ConcurrentHashMap<String, Principal>();
    private final Map<String, ApiKeyInfo> metadata = new ConcurrentHashMap<String, ApiKeyInfo>();
    private final java.util.Set<String> users = ConcurrentHashMap.newKeySet();

    @Override
    public void register(String apiKey, Principal principal) {
        if (apiKey == null || apiKey.isBlank() || principal == null) {
            throw new IllegalArgumentException("apiKey and principal are required");
        }
        String hash = ApiKeyStore.sha256(apiKey);
        Instant now = Instant.now();
        keys.put(hash, principal);
        metadata.put(hash, new ApiKeyInfo(
                hash, hash.substring(0, 12) + "...", principal.userId(), principal.tenantId(),
                principal.roles(), true, now, now));
        registerUser(principal);
    }

    @Override
    public Optional<Principal> authenticate(String apiKey) {
        if (apiKey == null || apiKey.isBlank()) return Optional.empty();
        return Optional.ofNullable(keys.get(ApiKeyStore.sha256(apiKey)));
    }

    @Override
    public List<ApiKeyInfo> listByTenant(String tenantId) {
        return metadata.values().stream()
                .filter(info -> info.tenantId().equals(tenantId))
                .sorted(Comparator.comparing(ApiKeyInfo::createdAt).reversed())
                .toList();
    }

    @Override
    public boolean revokeByHash(String tenantId, String keyHash) {
        ApiKeyInfo existing = metadata.get(keyHash);
        if (existing == null || !existing.tenantId().equals(tenantId)) return false;
        keys.remove(keyHash);
        metadata.put(keyHash, new ApiKeyInfo(
                existing.keyHash(), existing.keyPreview(), existing.userId(), existing.tenantId(),
                existing.roles(), false, existing.createdAt(), Instant.now()));
        return true;
    }

    @Override
    public boolean isEmpty() {
        return keys.isEmpty();
    }

    @Override
    public boolean userExists(String tenantId, String userId) {
        return users.contains(tenantId + "\u0000" + userId);
    }

    @Override
    public void registerUser(Principal principal) {
        if (principal != null) users.add(principal.tenantId() + "\u0000" + principal.userId());
    }
}
