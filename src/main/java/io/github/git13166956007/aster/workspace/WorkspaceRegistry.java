package io.github.git13166956007.aster.workspace;

import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.ApiKeyStore;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.security.TenantContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import tools.jackson.databind.JsonNode;
import io.github.git13166956007.aster.tool.ToolExecutionContext;

/**
 * Tenant-scoped workspace registry with per-user membership and selection.
 * Legacy profiles without an owner remain tenant-visible for compatibility.
 */
public final class WorkspaceRegistry {
    private final WorkspaceStore store;
    private final ApiKeyStore identities;
    private final Path managedRoot;
    private final String defaultDirectory;
    private final long defaultMaxReadBytes;
    private final long defaultMaxWriteBytes;
    private final boolean defaultWriteEnabled;
    private final int defaultTimeoutSeconds;
    private final long defaultMaxOutputBytes;
    private final Set<String> defaultAllowedCommands;
    private final Map<String, WorkspaceProfileData> profiles = new LinkedHashMap<String, WorkspaceProfileData>();

    public WorkspaceRegistry(WorkspaceStore store, String directory, long maxReadBytes, long maxWriteBytes,
                             boolean writeEnabled, int maxProcessTimeoutSeconds, long maxProcessOutputBytes,
                             Set<String> allowedCommands) {
        this(store, directory, maxReadBytes, maxWriteBytes, writeEnabled, maxProcessTimeoutSeconds,
                maxProcessOutputBytes, allowedCommands, null, null);
    }

    public WorkspaceRegistry(WorkspaceStore store, String directory, long maxReadBytes, long maxWriteBytes,
                             boolean writeEnabled, int maxProcessTimeoutSeconds, long maxProcessOutputBytes,
                             Set<String> allowedCommands, String managedRoot) {
        this(store, directory, maxReadBytes, maxWriteBytes, writeEnabled, maxProcessTimeoutSeconds,
                maxProcessOutputBytes, allowedCommands, managedRoot, null);
    }

    public WorkspaceRegistry(WorkspaceStore store, String directory, long maxReadBytes, long maxWriteBytes,
                             boolean writeEnabled, int maxProcessTimeoutSeconds, long maxProcessOutputBytes,
                             Set<String> allowedCommands, String managedRoot, ApiKeyStore identities) {
        this.store = store;
        this.identities = identities;
        this.managedRoot = managedRoot == null || managedRoot.isBlank() ? null
                : Path.of(normalizeDirectory(managedRoot));
        this.defaultDirectory = directory;
        this.defaultMaxReadBytes = maxReadBytes;
        this.defaultMaxWriteBytes = maxWriteBytes;
        this.defaultWriteEnabled = writeEnabled;
        this.defaultTimeoutSeconds = maxProcessTimeoutSeconds;
        this.defaultMaxOutputBytes = maxProcessOutputBytes;
        this.defaultAllowedCommands = normalizeCommands(allowedCommands);
        try {
            profiles.putAll(index(store.list().stream().filter(profile -> matchesTenant(profile)).toList()));
            ensureDefaultForCurrentUser(directory, maxReadBytes, maxWriteBytes, writeEnabled,
                    maxProcessTimeoutSeconds, maxProcessOutputBytes, allowedCommands);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to load workspaces", exception);
        }
    }

    private void refreshTenant() {
        try {
            String tenant = TenantContext.get();
            profiles.entrySet().removeIf(entry -> !tenant.equals(entry.getValue().tenantId()));
            profiles.putAll(index(store.list().stream()
                    .filter(profile -> tenant.equals(profile.tenantId())).toList()));
        } catch (Exception exception) {
            throw new IllegalStateException("failed to refresh workspaces", exception);
        }
    }

    private void ensureDefaultForCurrentUser(String directory, long maxReadBytes, long maxWriteBytes,
                                             boolean writeEnabled, int maxProcessTimeoutSeconds,
                                             long maxProcessOutputBytes, Set<String> allowedCommands) throws Exception {
        if (profiles.values().stream().anyMatch(profile -> matchesTenant(profile)
                && "default".equals(profile.id()))) return;
        String fallbackId = managedRoot == null ? "default" : UUID.randomUUID().toString();
        if (profiles.values().stream().anyMatch(profile -> matchesTenant(profile)
                && currentUserId().equals(profile.ownerUserId()))) return;
        String fallbackDirectory = managedRoot == null ? normalizeDirectory(directory)
                : normalizeDirectory(managedRoot.resolve("defaults-" + fallbackId).toString());
        WorkspaceProfileData fallback = new WorkspaceProfileData(fallbackId,
                managedRoot == null ? "Default workspace" : "Default workspace " + fallbackId,
                fallbackDirectory, true, true, writeEnabled,
                validBytes(maxReadBytes, "maxReadBytes"),
                validBytes(maxWriteBytes, "maxWriteBytes"),
                validTimeout(maxProcessTimeoutSeconds),
                validBytes(maxProcessOutputBytes, "maxProcessOutputBytes"),
                normalizeCommands(allowedCommands), TenantContext.get(), currentUserId(), "personal",
                currentUserId(), null);
        profiles.put(fallback.id(), fallback);
        store.create(fallback);
        store.saveMember(new WorkspaceMember(fallback.id(), currentUserId(), "owner"));
    }

    public synchronized List<WorkspaceProfile> list() {
        refreshTenant();
        provisionDefaultsAtRefresh();
        return profiles.values().stream()
                .filter(this::canAccess)
                .sorted(Comparator.comparing((WorkspaceProfileData profile) ->
                                currentUserId().equals(profile.activeUserId())).reversed()
                        .thenComparing(WorkspaceProfileData::name))
                .map(this::profileView).map(WorkspaceProfile::from).toList();
    }

    public synchronized WorkspaceProfile find(String id) {
        refreshTenant();
        WorkspaceProfileData profile = profiles.get(id);
        if (profile == null || !canAccess(profile)) return null;
        return WorkspaceProfile.from(profileView(profile));
    }

    private WorkspaceProfileData profileView(WorkspaceProfileData profile) {
        String selected;
        try {
            selected = store.selectedWorkspace(TenantContext.get(), currentUserId());
        } catch (Exception exception) {
            throw new IllegalStateException("failed to read selected workspace", exception);
        }
        boolean active = profile.enabled() && (selected != null ? selected.equals(profile.id()) : profile.active()
                && (profile.activeUserId() == null || currentUserId().equals(profile.activeUserId())));
        return new WorkspaceProfileData(profile.id(), profile.name(), profile.directory(), profile.enabled(),
                active, profile.writeEnabled(), profile.maxReadBytes(), profile.maxWriteBytes(),
                profile.maxProcessTimeoutSeconds(), profile.maxProcessOutputBytes(), profile.allowedCommands(),
                profile.tenantId(), profile.ownerUserId(), profile.kind(), profile.activeUserId(),
                profile.networkName());
    }

    /** Returns the authenticated user's role in a workspace, or null when access is denied. */
    public synchronized WorkspaceMember membership(String id) {
        refreshTenant();
        WorkspaceProfileData profile = profiles.get(id);
        if (profile == null || !matchesTenant(profile)) return null;
        String user = currentUserId();
        Principal currentPrincipal = SecurityContext.get();
        if (currentPrincipal != null && currentPrincipal.hasRole("system")) {
            return new WorkspaceMember(id, user, "admin");
        }
        if (profile.ownerUserId() == null || profile.ownerUserId().isBlank()) {
            Principal principal = SecurityContext.get();
            return principal == null || principal.hasRole("admin")
                    ? new WorkspaceMember(id, user, "legacy") : null;
        }
        if (user.equals(profile.ownerUserId())) return new WorkspaceMember(id, user, "owner");
        try {
            return store.members(id).stream().filter(member -> member.userId().equals(user))
                    .findFirst().orElse(null);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to read workspace membership", exception);
        }
    }

    public synchronized WorkspaceProfile requireAccessible(String id) {
        refreshTenant();
        WorkspaceProfileData profile = profiles.get(id);
        if (profile == null || !profile.enabled() || !canAccess(profile)) {
            throw new IllegalArgumentException("unknown or disabled workspace: " + id);
        }
        return WorkspaceProfile.from(profile);
    }

    public synchronized WorkspaceProfile active() {
        refreshTenant();
        provisionDefaultsAtRefresh();
        String selectedId;
        try {
            selectedId = store.selectedWorkspace(TenantContext.get(), currentUserId());
        } catch (Exception exception) {
            throw new IllegalStateException("failed to read selected workspace", exception);
        }
        WorkspaceProfileData selected = selectedId == null ? null : profiles.get(selectedId);
        if (selected != null && selected.enabled() && canAccess(selected)) {
            return WorkspaceProfile.from(profileView(selected));
        }
        WorkspaceProfileData fallback = profiles.values().stream()
                .filter(profile -> profile.enabled() && canAccess(profile))
                .sorted(Comparator.comparing((WorkspaceProfileData profile) ->
                                currentUserId().equals(profile.activeUserId())).reversed()
                        .thenComparing(WorkspaceProfileData::name))
                .findFirst().orElse(null);
        if (fallback != null) {
            selectCurrentUser(fallback.id());
            return WorkspaceProfile.from(profileView(fallback));
        }
        if (managedRoot == null) {
            throw new IllegalStateException("no enabled workspace is active");
        }
        if (profiles.values().stream().anyMatch(profile -> matchesTenant(profile)
                && currentUserId().equals(profile.ownerUserId()))) {
            throw new IllegalStateException("no enabled workspace is active");
        }
        try {
            return provision(profileDefaults());
        } catch (Exception exception) {
            throw new IllegalStateException("failed to provision a personal workspace", exception);
        }
    }

    /**
     * Resolves the workspace pinned to the current Agent Run before falling
     * back to the user's selected workspace for non-Agent callers.
     */
    public synchronized WorkspaceProfile current() {
        var context = ToolExecutionContext.current();
        if (context != null && context.workspaceId() != null && !context.workspaceId().isBlank()) {
            return requireAccessible(context.workspaceId());
        }
        return active();
    }

    private void selectCurrentUser(String workspaceId) {
        try {
            store.markActive(TenantContext.get(), currentUserId(), workspaceId);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to select workspace", exception);
        }
    }

    private WorkspaceProfileData profileDefaults() {
        // A deleted workspace ID must never be reused for its replacement: an
        // in-flight request may still carry authority for the old lifecycle.
        String id = UUID.randomUUID().toString();
        String directory = managedRoot == null ? normalizeDirectory(defaultDirectory)
                : normalizeDirectory(managedRoot.resolve("users/" + id).toString());
        return new WorkspaceProfileData(id, "Personal workspace " + id, directory, true, true,
                defaultWriteEnabled, validBytes(defaultMaxReadBytes, "maxReadBytes"),
                validBytes(defaultMaxWriteBytes, "maxWriteBytes"), validTimeout(defaultTimeoutSeconds),
                validBytes(defaultMaxOutputBytes, "maxProcessOutputBytes"), defaultAllowedCommands,
                TenantContext.get(), currentUserId(), "personal", currentUserId(), null);
    }

    private WorkspaceProfile provision(WorkspaceProfileData profile) throws Exception {
        WorkspaceProfileData existing = profiles.get(profile.id());
        if (existing != null) {
            if (!existing.enabled() || !canAccess(existing)) {
                throw new IllegalStateException("personal workspace is unavailable");
            }
            return WorkspaceProfile.from(profileView(existing));
        }
        createProfile(profile);
        try {
            store.saveMember(new WorkspaceMember(profile.id(), currentUserId(), "owner"));
        } catch (Exception exception) {
            throw new IllegalStateException("failed to save personal workspace owner", exception);
        }
        selectCurrentUser(profile.id());
        ensureActive();
        return WorkspaceProfile.from(profile);
    }

    private void provisionDefaultsAtRefresh() {
        if (managedRoot == null) return;
        Principal principal = SecurityContext.get();
        if (principal != null && principal.hasRole("system")) return;
        if (profiles.values().stream().anyMatch(profile -> matchesTenant(profile)
                && currentUserId().equals(profile.ownerUserId()))) return;
        if (SecurityContext.get() == null) return;
        try {
            provision(profileDefaults());
        } catch (Exception exception) {
            throw new IllegalStateException("failed to provision a personal workspace", exception);
        }
    }

    public synchronized WorkspaceMember activeMembership() {
        WorkspaceProfile profile = active();
        WorkspaceMember member = membership(profile.id());
        if (member == null) throw new IllegalStateException("current user is not a workspace member");
        return member;
    }

    private boolean canAccess(WorkspaceProfileData profile) {
        if (!matchesTenant(profile)) return false;
        Principal currentPrincipal = SecurityContext.get();
        if (currentPrincipal != null && currentPrincipal.hasRole("system")) return true;
        String user = currentUserId();
        if (profile.ownerUserId() == null || profile.ownerUserId().isBlank()) {
            Principal principal = SecurityContext.get();
            return principal == null || principal.hasRole("admin");
        }
        if (user.equals(profile.ownerUserId())) return true;
        try {
            return store.members(profile.id()).stream().anyMatch(member -> member.userId().equals(user));
        } catch (Exception exception) {
            throw new IllegalStateException("failed to read workspace membership", exception);
        }
    }

    private static boolean matchesTenant(WorkspaceProfileData profile) {
        String tenant = TenantContext.get();
        return profile.tenantId() == null ? "default".equals(tenant) : profile.tenantId().equals(tenant);
    }

    private static String currentUserId() {
        Principal principal = SecurityContext.get();
        return principal == null || principal.userId().isBlank() ? "local" : principal.userId();
    }

    public synchronized WorkspaceProfile create(String name, String directory, Boolean enabled, Boolean active,
                                                 Boolean writeEnabled, Long maxReadBytes, Long maxWriteBytes,
                                                 Integer maxProcessTimeoutSeconds, Long maxProcessOutputBytes,
                                                 Set<String> allowedCommands) {
        return create(name, directory, enabled, active, writeEnabled, maxReadBytes, maxWriteBytes,
                maxProcessTimeoutSeconds, maxProcessOutputBytes, allowedCommands, "personal");
    }

    public synchronized WorkspaceProfile create(String name, String directory, Boolean enabled, Boolean active,
                                                 Boolean writeEnabled, Long maxReadBytes, Long maxWriteBytes,
                                                 Integer maxProcessTimeoutSeconds, Long maxProcessOutputBytes,
                                                 Set<String> allowedCommands, String kind) {
        refreshTenant();
        String normalizedKind = kind == null || kind.isBlank() ? "personal" : kind.trim().toLowerCase(Locale.ROOT);
        if (!Set.of("personal", "shared", "legacy").contains(normalizedKind)) {
            throw new IllegalArgumentException("workspace kind must be personal, shared, or legacy");
        }
        String id = UUID.randomUUID().toString();
        boolean nextEnabled = enabled == null || enabled;
        boolean nextActive = nextEnabled && (Boolean.TRUE.equals(active)
                || profiles.values().stream().noneMatch(profile -> profile.active() && profile.enabled()
                && canAccess(profile)));
        String workspaceDirectory = managedRoot == null ? normalizeDirectory(directory)
                : normalizeDirectory(managedRoot.resolve(id).toString());
        WorkspaceProfileData profile = new WorkspaceProfileData(id, required(name, "name"), workspaceDirectory,
                nextEnabled, nextActive, Boolean.TRUE.equals(writeEnabled),
                validBytes(maxReadBytes == null ? 1_000_000 : maxReadBytes, "maxReadBytes"),
                validBytes(maxWriteBytes == null ? 1_000_000 : maxWriteBytes, "maxWriteBytes"),
                validTimeout(maxProcessTimeoutSeconds == null ? 120 : maxProcessTimeoutSeconds),
                validBytes(maxProcessOutputBytes == null ? 1_000_000 : maxProcessOutputBytes, "maxProcessOutputBytes"),
                normalizeCommands(allowedCommands), TenantContext.get(), currentUserId(), normalizedKind,
                nextActive ? currentUserId() : null, null);
        if (profiles.values().stream().anyMatch(item -> matchesTenant(item)
                && item.name().equalsIgnoreCase(profile.name()))) {
            throw new IllegalArgumentException("workspace name already exists: " + profile.name());
        }
        if (nextActive) deactivateAll();
        createProfile(profile);
        try {
            store.saveMember(new WorkspaceMember(id, currentUserId(), "owner"));
        } catch (Exception exception) {
            throw new IllegalStateException("failed to save workspace owner", exception);
        }
        rememberSelection(id);
        ensureActive();
        return WorkspaceProfile.from(profileView(profiles.get(id)));
    }

    public synchronized WorkspaceProfile update(String id, JsonNode patch) {
        refreshTenant();
        if (patch == null || !patch.isObject()) throw new IllegalArgumentException("workspace patch must be a JSON object");
        WorkspaceProfileData current = require(id);
        requireManager(current);
        String name = text(patch, "name", current.name());
        if (!name.equalsIgnoreCase(current.name()) && profiles.values().stream()
                .anyMatch(item -> matchesTenant(item) && item.name().equalsIgnoreCase(name))) {
            throw new IllegalArgumentException("workspace name already exists: " + name);
        }
        boolean enabled = booleanValue(patch, "enabled", current.enabled());
        boolean active = enabled && booleanValue(patch, "active", current.active());
        String kind = text(patch, "kind", current.kind()).trim().toLowerCase(Locale.ROOT);
        if (!Set.of("personal", "shared", "legacy").contains(kind)) {
            throw new IllegalArgumentException("workspace kind must be personal, shared, or legacy");
        }
        String networkName = current.networkName();
        if (patch.has("networkName")) {
            Principal principal = SecurityContext.get();
            if (principal == null || !principal.hasRole("admin")) {
                throw new IllegalArgumentException("only administrators may change workspace network policy");
            }
            networkName = blankToNull(patch.path("networkName").asText(null));
            if (networkName != null && Set.of("host", "bridge", "default", "none").contains(networkName.toLowerCase(Locale.ROOT))) {
                throw new IllegalArgumentException("reserved Docker network cannot be assigned to a workspace");
            }
        }
        WorkspaceProfileData updated = new WorkspaceProfileData(id, required(name, "name"),
                managedRoot == null && patch.has("directory")
                        ? normalizeDirectory(text(patch, "directory", current.directory())) : current.directory(),
                enabled, active, booleanValue(patch, "writeEnabled", current.writeEnabled()),
                longValue(patch, "maxReadBytes", current.maxReadBytes(), "maxReadBytes"),
                longValue(patch, "maxWriteBytes", current.maxWriteBytes(), "maxWriteBytes"),
                intValue(patch, "maxProcessTimeoutSeconds", current.maxProcessTimeoutSeconds(), "maxProcessTimeoutSeconds"),
                longValue(patch, "maxProcessOutputBytes", current.maxProcessOutputBytes(), "maxProcessOutputBytes"),
                patch.has("allowedCommands") ? normalizeCommands(patch.path("allowedCommands")) : current.allowedCommands(),
                current.tenantId(), current.ownerUserId(), kind, current.activeUserId(),
                networkName);
        if (active) deactivateAll();
        save(updated);
        if (active) {
            rememberSelection(id);
            try {
                store.markActive(TenantContext.get(), currentUserId(), id);
            } catch (Exception exception) {
                throw new IllegalStateException("failed to mark workspace active", exception);
            }
        }
        ensureActive();
        return WorkspaceProfile.from(profileView(profiles.get(id)));
    }

    public synchronized WorkspaceProfile activate(String id) {
        refreshTenant();
        WorkspaceProfileData target = require(id);
        if (!target.enabled()) throw new IllegalArgumentException("workspace is disabled: " + id);
        rememberSelection(id);
        try {
            store.markActive(TenantContext.get(), currentUserId(), id);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to mark workspace active", exception);
        }
        profiles.put(id, copy(target, true, true));
        return WorkspaceProfile.from(profileView(profiles.get(id)));
    }

    public synchronized boolean delete(String id) {
        refreshTenant();
        WorkspaceProfileData target = profiles.get(id);
        if (target == null || !canAccess(target)) return false;
        requireManager(target);
        profiles.remove(id);
        try {
            store.delete(id);
            ensureActive();
            return true;
        } catch (Exception exception) {
            throw new IllegalStateException("failed to delete workspace", exception);
        }
    }

    public synchronized List<WorkspaceMember> members(String id) {
        refreshTenant();
        WorkspaceProfileData profile = require(id);
        try {
            return store.members(profile.id());
        } catch (Exception exception) {
            throw new IllegalStateException("failed to read workspace membership", exception);
        }
    }

    public synchronized WorkspaceMember addMember(String id, String userId, String role) {
        refreshTenant();
        WorkspaceProfileData profile = require(id);
        requireManager(profile);
        WorkspaceMember member = new WorkspaceMember(profile.id(), required(userId, "userId"), role);
        if ("owner".equals(member.role())) {
            throw new IllegalArgumentException("owner role is reserved for the workspace creator");
        }
        if (identities != null && !identities.userExists(profile.tenantId(), member.userId())) {
            throw new IllegalArgumentException("workspace member does not exist in this tenant");
        }
        try {
            store.saveMember(member);
            return member;
        } catch (Exception exception) {
            throw new IllegalStateException("failed to save workspace member", exception);
        }
    }

    public synchronized void removeMember(String id, String userId) {
        refreshTenant();
        WorkspaceProfileData profile = require(id);
        requireManager(profile);
        if (profile.ownerUserId() != null && profile.ownerUserId().equals(userId)) {
            throw new IllegalArgumentException("workspace owner cannot be removed");
        }
        try {
            store.deleteMember(profile.id(), userId);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to remove workspace member", exception);
        }
    }

    private void requireManager(WorkspaceProfileData profile) {
        String user = currentUserId();
        if (profile.ownerUserId() != null && profile.ownerUserId().equals(user)) return;
        try {
            if (store.members(profile.id()).stream().anyMatch(member -> member.userId().equals(user)
                    && ("owner".equals(member.role()) || "admin".equals(member.role())))) return;
        } catch (Exception exception) {
            throw new IllegalStateException("failed to read workspace membership", exception);
        }
        Principal principal = SecurityContext.get();
        if (principal != null && principal.hasRole("admin")) return;
        throw new IllegalArgumentException("workspace management access denied: " + profile.id());
    }

    private void rememberSelection(String workspaceId) {
        try {
            store.saveSelectedWorkspace(TenantContext.get(), currentUserId(), workspaceId);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to save selected workspace", exception);
        }
    }

    private void normalizeActiveSelection() {
        boolean retained = false;
        for (WorkspaceProfileData profile : new ArrayList<WorkspaceProfileData>(profiles.values())) {
            if (profile.active() && profile.enabled() && !retained) {
                retained = true;
            } else if (profile.active()) {
                save(copy(profile, profile.enabled(), false));
            }
        }
        if (!retained) ensureActive();
    }

    private void deactivateAll() {
        for (WorkspaceProfileData profile : new ArrayList<WorkspaceProfileData>(profiles.values())) {
            if (profile.active() && currentUserId().equals(profile.activeUserId())) {
                save(copy(profile, profile.enabled(), false));
            }
        }
    }

    private void ensureActive() {
        if (profiles.values().stream().anyMatch(profile -> profile.active() && profile.enabled()
                && canAccess(profile))) return;
        profiles.values().stream().filter(profile -> profile.enabled() && canAccess(profile)).findFirst().ifPresent(profile ->
                save(copy(profile, true, true)));
    }

    private void save(WorkspaceProfileData profile) {
        try {
            store.update(profile);
            profiles.put(profile.id(), profile);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to save workspace", exception);
        }
    }

    private void createProfile(WorkspaceProfileData profile) {
        try {
            store.create(profile);
            profiles.put(profile.id(), profile);
        } catch (Exception exception) {
            throw new IllegalStateException("failed to create workspace", exception);
        }
    }

    private WorkspaceProfileData require(String id) {
        WorkspaceProfileData profile = profiles.get(id);
        if (profile == null || !canAccess(profile)) {
            throw new IllegalArgumentException("unknown workspace: " + id);
        }
        return profile;
    }

    private static WorkspaceProfileData copy(WorkspaceProfileData value, boolean enabled, boolean active) {
        return new WorkspaceProfileData(value.id(), value.name(), value.directory(), enabled, active,
                value.writeEnabled(), value.maxReadBytes(), value.maxWriteBytes(), value.maxProcessTimeoutSeconds(),
                value.maxProcessOutputBytes(), value.allowedCommands(), value.tenantId(), value.ownerUserId(),
                value.kind(), value.activeUserId(), value.networkName());
    }

    private static Map<String, WorkspaceProfileData> index(List<WorkspaceProfileData> values) {
        Map<String, WorkspaceProfileData> result = new LinkedHashMap<String, WorkspaceProfileData>();
        for (WorkspaceProfileData value : values) result.put(value.id(), value);
        return result;
    }

    private static String normalizeDirectory(String value) {
        if (value == null || value.isBlank()) throw new IllegalArgumentException("directory must not be blank");
        try {
            return Files.createDirectories(Path.of(value).toAbsolutePath().normalize()).toRealPath().toString();
        } catch (Exception exception) {
            throw new IllegalArgumentException("workspace directory is not usable: " + value, exception);
        }
    }

    private static Set<String> normalizeCommands(Set<String> values) {
        Set<String> result = new LinkedHashSet<String>();
        if (values == null) return result;
        for (String value : values) {
            if (value == null || value.isBlank()) continue;
            String command = value.trim();
            if (command.contains("/") || command.contains("\\") || !command.matches("[A-Za-z0-9._-]+")) {
                throw new IllegalArgumentException("invalid allowlisted command: " + command);
            }
            result.add(command);
        }
        return Set.copyOf(result);
    }

    private static Set<String> normalizeCommands(JsonNode values) {
        if (values == null || values.isNull()) return Set.of();
        if (!values.isArray()) throw new IllegalArgumentException("allowedCommands must be an array");
        Set<String> commands = new LinkedHashSet<String>();
        for (JsonNode value : values) commands.add(value.asText(null));
        return normalizeCommands(commands);
    }

    private static String required(String value, String field) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String text(JsonNode patch, String field, String fallback) {
        return patch.has(field) && !patch.path(field).isNull() ? patch.path(field).asText() : fallback;
    }

    private static boolean booleanValue(JsonNode patch, String field, boolean fallback) {
        return patch.has(field) && !patch.path(field).isNull() ? patch.path(field).asBoolean() : fallback;
    }

    private static long longValue(JsonNode patch, String field, long fallback, String label) {
        long value = patch.has(field) && !patch.path(field).isNull() ? patch.path(field).asLong(-1) : fallback;
        return validBytes(value, label);
    }

    private static int intValue(JsonNode patch, String field, int fallback, String label) {
        int value = patch.has(field) && !patch.path(field).isNull() ? patch.path(field).asInt(-1) : fallback;
        if (value < 1 || value > 3600) throw new IllegalArgumentException(label + " must be between 1 and 3600");
        return value;
    }

    private static long validBytes(long value, String label) {
        if (value < 1 || value > 50_000_000) {
            throw new IllegalArgumentException(label + " must be between 1 and 50000000");
        }
        return value;
    }

    private static int validTimeout(int value) {
        if (value < 1 || value > 3600) {
            throw new IllegalArgumentException("maxProcessTimeoutSeconds must be between 1 and 3600");
        }
        return value;
    }
}
