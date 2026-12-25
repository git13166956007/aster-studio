package io.github.git13166956007.aster.memory;

import java.util.List;
import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ChatModel;
import io.github.git13166956007.aster.agent.ModelResponse;
import io.github.git13166956007.aster.tool.ToolDefinition;
import io.github.git13166956007.aster.security.TenantContext;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.workspace.WorkspaceRegistry;
import io.github.git13166956007.aster.context.ConversationStore;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

public final class MemoryManager {
    private final MemoryStore store;
    private final ObjectMapper objectMapper;
    private final WorkspaceMemoryDocument workspaceMemory;
    private final WorkspaceRegistry workspaces;
    private final ConversationStore conversations;
    private final MemorySyncOutbox outbox;
    private final UserMemoryDocument userMemory;

    public MemoryManager(MemoryStore store) {
        this(store, new ObjectMapper());
    }

    public MemoryManager(MemoryStore store, ObjectMapper objectMapper) {
        this(store, objectMapper, null);
    }

    public MemoryManager(MemoryStore store, ObjectMapper objectMapper, WorkspaceMemoryDocument workspaceMemory) {
        this(store, objectMapper, workspaceMemory, null);
    }

    public MemoryManager(MemoryStore store, ObjectMapper objectMapper, WorkspaceMemoryDocument workspaceMemory,
                         WorkspaceRegistry workspaces) {
        this(store, objectMapper, workspaceMemory, workspaces, null);
    }

    public MemoryManager(MemoryStore store, ObjectMapper objectMapper, WorkspaceMemoryDocument workspaceMemory,
                         WorkspaceRegistry workspaces, ConversationStore conversations) {
        this.store = store;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.workspaceMemory = workspaceMemory;
        this.workspaces = workspaces;
        this.conversations = conversations;
        this.outbox = null;
        this.userMemory = null;
    }

    public MemoryManager(MemoryStore store, ObjectMapper objectMapper, WorkspaceMemoryDocument workspaceMemory,
                         WorkspaceRegistry workspaces, ConversationStore conversations,
                         MemorySyncOutbox outbox) {
        this.store = store;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.workspaceMemory = workspaceMemory;
        this.workspaces = workspaces;
        this.conversations = conversations;
        this.outbox = outbox;
        this.userMemory = null;
    }

    public MemoryManager(MemoryStore store, ObjectMapper objectMapper, WorkspaceMemoryDocument workspaceMemory,
                         WorkspaceRegistry workspaces, ConversationStore conversations,
                         MemorySyncOutbox outbox, UserMemoryDocument userMemory) {
        this.store = store;
        this.objectMapper = objectMapper == null ? new ObjectMapper() : objectMapper;
        this.workspaceMemory = workspaceMemory;
        this.workspaces = workspaces;
        this.conversations = conversations;
        this.outbox = outbox;
        this.userMemory = userMemory;
    }

    public List<MemoryRecord> list(String namespace, String subjectKey, int limit) throws Exception {
        authorize(namespace, subjectKey, false);
        String resolved = resolvedSubject(namespace, required(subjectKey, "subjectKey"));
        if (canonical(namespace)) recoverWorkspace(resolved);
        return store.list(tenantNamespace(namespace), resolved, limit).stream()
                .map(data -> view(data, canonical(namespace))).toList();
    }

    public List<MemoryRecord> search(String namespace, String subjectKey, String query, int limit) throws Exception {
        authorize(namespace, subjectKey, false);
        String resolved = resolvedSubject(namespace, required(subjectKey, "subjectKey"));
        if (canonical(namespace)) recoverWorkspace(resolved);
        if (canonical(namespace)) {
            String needle = query == null ? "" : query.toLowerCase(java.util.Locale.ROOT);
            return store.list(tenantNamespace(namespace), resolved, 100).stream()
                    .map(data -> view(data, true))
                    .filter(record -> needle.isBlank()
                            || record.content().toLowerCase(java.util.Locale.ROOT).contains(needle))
                    .limit(Math.max(1, Math.min(limit, 100))).toList();
        }
        return store.search(tenantNamespace(namespace), resolved, query, limit)
                .stream().map(MemoryRecord::from).toList();
    }

    /** Recover committed operations when an authorized user first accesses a workspace. */
    public void recoverWorkspace(String workspaceId) throws Exception {
        if (outbox == null || workspaces == null) return;
        var workspace = workspaceId == null || workspaceId.isBlank()
                ? workspaces.current() : workspaces.requireAccessible(workspaceId);
        var previous = SecurityContext.get();
        String previousTenant = TenantContext.get();
        try {
            SecurityContext.set(new io.github.git13166956007.aster.security.Principal(
                    "system", previousTenant, java.util.Set.of("system")));
            outbox.replay(workspace.id());
        } finally {
            if (previous == null) {
                SecurityContext.clear();
                TenantContext.set(previousTenant);
            } else {
                SecurityContext.set(previous);
            }
        }
    }

    /** Serialize managed document edits with recovery and other application instances. */
    public <T> T editWorkspaceDocument(String workspaceId, java.util.concurrent.Callable<T> edit)
            throws Exception {
        requireWorkspaceWriter(workspaceId);
        if (outbox == null) return edit.call();
        return outbox.withWorkspaceLock(workspaceId, () -> {
            recoverWorkspace(workspaceId);
            return edit.call();
        });
    }

    public synchronized MemoryRecord save(String namespace, String subjectKey, String type, String content,
                             String metadataJson, Double importance) throws Exception {
        authorize(namespace, required(subjectKey, "subjectKey"), true);
        String normalizedContent = required(content, "content");
        String normalizedSubject = resolvedSubject(namespace, required(subjectKey, "subjectKey"));
        double score = importance == null ? 0.5 : importance;
        if (!Double.isFinite(score) || score < 0 || score > 1) throw new IllegalArgumentException("importance must be between 0 and 1");
        boolean canonical = canonical(namespace);
        if (canonical && workspaces != null) requireWorkspaceWriter(normalizedSubject);
        if (canonical && !WorkspaceMemoryPolicy.acceptable(normalizedContent)) {
            throw new IllegalArgumentException("memory entry is not acceptable");
        }
        MemoryRecordData proposed = new MemoryRecordData(0, tenantNamespace(namespace),
                normalizedSubject, type == null || type.isBlank() ? "fact" : type.trim(),
                canonical ? "" : normalizedContent, metadataJson, score, null, null);
        if (canonical && outbox != null && outbox.transactional()) {
            return outbox.withWorkspaceLock(normalizedSubject, () -> {
                outbox.replay(normalizedSubject);
                MemoryRecordData saved = outbox.save(proposed, normalizedSubject, normalizedContent, "");
                outbox.replay(normalizedSubject);
                return view(saved, true);
            });
        }
        if (canonical && outbox != null) outbox.replay(normalizedSubject);
        MemoryRecordData saved = store.save(proposed);
        if (workspaceMemory != null && "conversation".equals(namespace)) {
            try {
                if (outbox != null) {
                    outbox.write(normalizedSubject, saved.id(), normalizedContent, score, saved.createdAt());
                    outbox.persist(normalizedSubject);
                }
                workspaceMemory.appendIndexed(normalizedSubject, saved.id(), normalizedContent,
                        score, saved.createdAt());
                workspaceMemory.indexMetadata(normalizedSubject, saved.id(), tenantNamespace(namespace),
                        normalizedContent, score);
                if (outbox != null) outbox.ack(normalizedSubject, saved.id());
            } catch (Exception exception) {
                try { workspaceMemory.removeEntryById(normalizedSubject, saved.id()); }
                catch (Exception ignored) { }
                try { if (outbox != null) outbox.ack(normalizedSubject, saved.id()); }
                catch (Exception ignored) { }
                if (saved.id() > 0) store.delete(saved.id());
                throw exception;
            }
        }
        return view(saved, canonical, normalizedContent);
    }

    public synchronized MemoryRecord update(long id, String type, String content, String metadataJson,
                               Double importance) throws Exception {
        MemoryRecordData current = store.find(id);
        if (current == null) throw new IllegalArgumentException("unknown memory: " + id);
        authorize(stripTenant(current.namespace()), current.subjectKey(), true);
        String expectedPrefix = "default".equals(TenantContext.get()) ? "" : TenantContext.get() + "::";
        if (!current.namespace().startsWith(expectedPrefix)) {
            throw new IllegalArgumentException("memory does not belong to current tenant: " + id);
        }
        boolean canonical = canonical(stripTenant(current.namespace()));
        String workspaceId = canonical ? canonicalWorkspaceId(current.subjectKey()) : null;
        if (canonical && workspaceId != null && outbox != null && outbox.transactional()) {
            return outbox.withWorkspaceLock(workspaceId,
                    () -> updateTransactional(id, type, content, metadataJson, importance, workspaceId));
        }
        if (workspaceId != null && outbox != null) {
            outbox.replay(workspaceId);
            current = store.find(id);
            if (current == null) throw new IllegalArgumentException("unknown memory: " + id);
        }
        String oldContent = canonical && workspaceId != null
                ? workspaceMemory.contentForMemoryId(workspaceId, id) : current.content();
        if (canonical && oldContent.isBlank()) oldContent = current.content();
        String normalizedContent = content == null ? oldContent : required(content, "content");
        double score = importance == null ? current.importance() : importance;
        if (!Double.isFinite(score) || score < 0 || score > 1) throw new IllegalArgumentException("importance must be between 0 and 1");
        MemoryRecordData updated = new MemoryRecordData(id, current.namespace(), current.subjectKey(),
                type == null || type.isBlank() ? current.memoryType() : type.trim(),
                canonical ? "" : normalizedContent,
                metadataJson == null ? current.metadataJson() : metadataJson, score,
                current.createdAt(), current.updatedAt());
        MemoryRecordData saved = store.save(updated);
        if (canonical && workspaceId != null && WorkspaceMemoryPolicy.acceptable(normalizedContent)) {
            try {
                if (outbox != null) {
                    outbox.write(workspaceId, id, normalizedContent, score, current.createdAt(), oldContent);
                    outbox.persist(workspaceId);
                }
                workspaceMemory.replaceEntryById(workspaceId, id, normalizedContent, score, current.createdAt());
                workspaceMemory.indexMetadata(workspaceId, id, current.namespace(), normalizedContent, score);
                if (outbox != null) outbox.ack(workspaceId, id);
            } catch (Exception exception) {
                try {
                    workspaceMemory.replaceEntryById(workspaceId, id, oldContent, current.importance(),
                            current.createdAt());
                } catch (Exception ignored) { }
                try { if (outbox != null) outbox.ack(workspaceId, id); }
                catch (Exception ignored) { }
                store.save(current);
                throw exception;
            }
        }
        return view(saved, canonical, normalizedContent);
    }

    public synchronized void delete(long id) throws Exception {
        MemoryRecordData current = store.find(id);
        if (current != null) authorize(stripTenant(current.namespace()), current.subjectKey(), true);
        if (current != null) {
            String expectedPrefix = "default".equals(TenantContext.get()) ? "" : TenantContext.get() + "::";
            if (!current.namespace().startsWith(expectedPrefix)) {
                throw new IllegalArgumentException("memory does not belong to current tenant: " + id);
            }
        } else {
            return;
        }
        boolean canonical = current != null && canonical(stripTenant(current.namespace()));
        String workspaceId = canonical ? canonicalWorkspaceId(current.subjectKey()) : null;
        if (canonical && workspaceId == null) {
            throw new IllegalArgumentException("workspace memory is no longer associated with a workspace");
        }
        if (canonical && workspaceId != null && outbox != null && outbox.transactional()) {
            outbox.withWorkspaceLock(workspaceId, () -> {
                outbox.replay(workspaceId);
                MemoryRecordData locked = store.find(id);
                if (locked == null) return null;
                String old = workspaceMemory.contentForMemoryId(workspaceId, id);
                if (old.isBlank()) throw new IllegalArgumentException("MEMORY.md entry could not be located; restore its marker");
                outbox.delete(locked, workspaceId, old);
                outbox.replay(workspaceId);
                return null;
            });
            return;
        }
        if (workspaceId != null && outbox != null) {
            outbox.replay(workspaceId);
            current = store.find(id);
            if (current == null) return;
        }
        String oldContent = canonical && workspaceId != null
                ? workspaceMemory.contentForMemoryId(workspaceId, id) : current == null ? null : current.content();
        if (canonical && workspaceId != null) {
            if (outbox != null) {
                outbox.delete(workspaceId, id);
                outbox.persist(workspaceId);
            }
            if (workspaceMemory.contentForMemoryId(workspaceId, id).isBlank()) {
                if (current == null || current.content().isBlank()) {
                    if (outbox != null) outbox.ack(workspaceId, id);
                    throw new IllegalArgumentException(
                            "MEMORY.md entry could not be located; restore the memory marker or run reindex");
                }
                workspaceMemory.removeEntry(workspaceId, null, current.content());
            } else {
                workspaceMemory.removeEntryById(workspaceId, id);
            }
        }
        try {
            store.delete(id);
            if (outbox != null) outbox.ack(workspaceId, id);
        } catch (Exception exception) {
            if (canonical && workspaceId != null && oldContent != null && !oldContent.isBlank()) {
                try {
                    workspaceMemory.appendIndexed(workspaceId, id, oldContent,
                            current.importance(), current.createdAt());
                    if (outbox != null) outbox.ack(workspaceId, id);
                } catch (Exception ignored) { }
            }
            throw exception;
        }
    }

    private MemoryRecord updateTransactional(long id, String type, String content, String metadataJson,
                                               Double importance, String workspaceId) throws Exception {
        outbox.replay(workspaceId);
        MemoryRecordData current = store.find(id);
        if (current == null || !workspaceId.equals(current.subjectKey())) {
            throw new IllegalArgumentException("unknown memory: " + id);
        }
        String oldContent = workspaceMemory.contentForMemoryId(workspaceId, id);
        if (oldContent.isBlank()) throw new IllegalArgumentException("MEMORY.md entry could not be located; restore its marker");
        String next = content == null ? oldContent : required(content, "content");
        double score = importance == null ? current.importance() : importance;
        if (!Double.isFinite(score) || score < 0 || score > 1) {
            throw new IllegalArgumentException("importance must be between 0 and 1");
        }
        if (!WorkspaceMemoryPolicy.acceptable(next)) throw new IllegalArgumentException("memory entry is not acceptable");
        MemoryRecordData updated = new MemoryRecordData(id, current.namespace(), current.subjectKey(),
                type == null || type.isBlank() ? current.memoryType() : type.trim(), "",
                metadataJson == null ? current.metadataJson() : metadataJson, score,
                current.createdAt(), current.updatedAt());
        MemoryRecordData saved = outbox.save(updated, workspaceId, next, oldContent);
        outbox.replay(workspaceId);
        return view(saved, true);
    }

    public synchronized boolean pruneExpiredWorkspaceMemory(String workspaceId, long id,
                                                             java.time.Duration maxAge,
                                                             double minimumConfidence) throws Exception {
        requireWorkspaceWriter(workspaceId);
        if (maxAge == null || maxAge.isNegative() || maxAge.isZero()
                || !Double.isFinite(minimumConfidence) || minimumConfidence < 0 || minimumConfidence > 1) {
            throw new IllegalArgumentException("invalid workspace memory maintenance policy");
        }
        java.util.concurrent.Callable<Boolean> action = () -> {
            if (outbox != null) outbox.replay(workspaceId);
            MemoryRecordData current = store.find(id);
            java.time.Instant cutoff = java.time.Instant.now().minus(maxAge);
            if (current == null || !workspaceId.equals(current.subjectKey())
                    || current.importance() >= minimumConfidence || current.updatedAt() == null
                    || !current.updatedAt().isBefore(cutoff)) return false;
            java.nio.file.Path file = java.nio.file.Path.of(workspaceMemory.path(workspaceId));
            if (!java.nio.file.Files.isRegularFile(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                    || !java.nio.file.Files.getLastModifiedTime(file, java.nio.file.LinkOption.NOFOLLOW_LINKS)
                            .toInstant().isBefore(cutoff)) return false;
            delete(id);
            return true;
        };
        return outbox == null ? action.call() : outbox.withWorkspaceLock(workspaceId, action);
    }

    /** Removes expired or low-confidence entries for one explicit tenant namespace. */
    public int prune(String namespace, String subjectKey, java.time.Duration maxAge) throws Exception {
        authorize(namespace, subjectKey, true);
        if (maxAge == null || maxAge.isNegative() || maxAge.isZero()) {
            throw new IllegalArgumentException("memory retention must be positive");
        }
        java.time.Instant cutoff = java.time.Instant.now().minus(maxAge);
        int removed = 0;
        for (MemoryRecordData memory : store.list(tenantNamespace(required(namespace, "namespace")),
                required(subjectKey, "subjectKey"), 100)) {
            if (memory.updatedAt() != null && memory.updatedAt().isBefore(cutoff) && memory.importance() < 0.7) {
                delete(memory.id());
                removed++;
            }
        }
        return removed;
    }

    public void removeMetadataIds(java.util.Collection<Long> ids) throws Exception {
        if (ids == null) return;
        for (Long id : ids) if (id != null) store.delete(id);
    }

    public String context(String namespace, String subjectKey, String query, int limit) throws Exception {
        List<MemoryRecord> memories = search(namespace, subjectKey, query, limit);
        if (memories.isEmpty()) return "";
        StringBuilder result = new StringBuilder("Relevant memories:\n");
        for (MemoryRecord memory : memories) {
            result.append("- [").append(memory.memoryType()).append("] ").append(memory.content()).append('\n');
        }
        return result.toString().trim();
    }

    public List<MemoryRecord> extractAndSave(ChatModel model, String apiKey, String modelId,
                                              String namespace, String subjectKey, String prompt,
                                              String answer, int maxRecords) throws Exception {
        return extractAndSave(model, apiKey, modelId, namespace, subjectKey, prompt, answer, maxRecords, List.of());
    }

    public List<MemoryRecord> extractAndSave(ChatModel model, String apiKey, String modelId,
                                              String namespace, String subjectKey, String prompt,
                                              String answer, int maxRecords,
                                              List<String> existingMemory) throws Exception {
        if (model == null) throw new IllegalArgumentException("model must not be null");
        String normalizedNamespace = required(namespace, "namespace");
        authorize(normalizedNamespace, required(subjectKey, "subjectKey"), true);
        String normalizedSubject = resolvedSubject(namespace, required(subjectKey, "subjectKey"));
        if ("conversation".equals(namespace) && workspaces != null) {
            var workspace = workspaces.requireAccessible(normalizedSubject);
            var member = workspaces.membership(workspace.id());
            if (member == null || !member.canWrite()) {
                throw new IllegalArgumentException("current user cannot write workspace memory");
            }
        }
        String userPrompt = required(prompt, "prompt");
        if (maxRecords < 1 || maxRecords > 20) throw new IllegalArgumentException("maxRecords must be between 1 and 20");
        String existingText = existingMemory == null || existingMemory.isEmpty() ? "" :
                "\n\nExisting MEMORY.md excerpts (do not duplicate):\n" + String.join("\n", existingMemory);
        String transcript = "User:\n" + userPrompt + "\n\nAssistant:\n" + (answer == null ? "" : answer)
                + existingText;
        ModelResponse response = model.complete(List.of(
                ChatMessage.system("Extract only durable user-specific memories from the conversation. "
                        + "Return JSON only in the form {\"memories\":[{\"scope\":\"workspace\","
                        + "\"type\":\"fact\",\"content\":\"...\",\"importance\":0.5}]}. "
                        + "Use scope=user only for stable personal preferences or corrections that should apply across "
                        + "all workspaces; use scope=workspace for project-specific facts. "
                        + "Use an empty array when there is nothing durable. Do not store transient task details,"
                        + " secrets, credentials, or your own response."),
                ChatMessage.user(transcript)), List.<ToolDefinition>of(), apiKey, modelId);
        JsonNode root = objectMapper.readTree(response.content() == null ? "{}" : response.content().trim());
        JsonNode values = root != null && root.isArray() ? root : root == null ? null : root.path("memories");
        if (values == null || values.isMissingNode() || values.isNull()) return List.of();
        if (!values.isArray()) throw new IllegalArgumentException("memory extractor returned invalid memories");
        List<MemoryRecordData> existing = new java.util.ArrayList<MemoryRecordData>(
                store.list(tenantNamespace(normalizedNamespace), normalizedSubject, 100));
        java.util.Set<String> existingFileEntries = new java.util.HashSet<String>();
        if (canonical(normalizedNamespace)) {
            for (String entry : workspaceMemory.entries(normalizedSubject)) {
                existingFileEntries.add(WorkspaceMemoryPolicy.normalize(entry));
            }
        }
        List<MemoryRecord> saved = new java.util.ArrayList<MemoryRecord>();
        int accepted = 0;
        for (JsonNode value : values) {
            if (accepted >= maxRecords) break;
            String content = required(value.path("content").asText(null), "memory content");
            if (content.length() > 2000 || content.matches(".*(?i)(sk-|api[_ -]?key|password|secret).*")) continue;
            String normalizedEntry = WorkspaceMemoryPolicy.normalize(content);
            if (existing.stream().anyMatch(memory -> content.equals(memory.content()))
                    || existingFileEntries.contains(normalizedEntry)) continue;
            String type = value.path("type").asText("fact").trim().toLowerCase(java.util.Locale.ROOT);
            if (!type.matches("[a-z0-9_-]{1,32}")) type = "fact";
            double importance = value.path("importance").isNumber() ? value.path("importance").asDouble() : 0.5;
            if (Double.isNaN(importance) || Double.isInfinite(importance) || importance < 0 || importance > 1) continue;
            if ("user".equalsIgnoreCase(value.path("scope").asText("")) && userMemory != null) {
                userMemory.append(content);
                existingFileEntries.add(normalizedEntry);
                accepted++;
                continue;
            }
            if (canonical(normalizedNamespace) && !WorkspaceMemoryPolicy.acceptable(content)) continue;
            MemoryRecord record = save(normalizedNamespace, normalizedSubject, type, content,
                    "{\"source\":\"auto\"}", importance);
            existingFileEntries.add(normalizedEntry);
            saved.add(record);
            accepted++;
        }
        return List.copyOf(saved);
    }

    private static String required(String value, String field) {
        if (value == null || value.trim().isEmpty()) throw new IllegalArgumentException(field + " must not be blank");
        return value.trim();
    }

    private static String tenantNamespace(String namespace) {
        String tenant = TenantContext.get();
        if (tenant == null || tenant.isBlank() || "default".equals(tenant)) return required(namespace, "namespace");
        return tenant + "::" + required(namespace, "namespace");
    }

    private static String stripTenant(String namespacedValue) {
        int separator = namespacedValue.indexOf("::");
        return separator > 0 ? namespacedValue.substring(separator + 2) : namespacedValue;
    }

    private void appendWorkspaceMemory(String subjectKey, String content) throws Exception {
        workspaceMemory.append(subjectKey, null, "- " + content.trim());
    }

    private boolean canonical(String namespace) {
        return workspaceMemory != null && "conversation".equals(namespace);
    }

    private String resolvedSubject(String namespace, String subjectKey) {
        if (!canonical(namespace)) return subjectKey;
        if (workspaces == null || workspaces.membership(subjectKey) != null) return subjectKey;
        if (conversations != null) {
            try {
                String workspaceId = conversations.workspaceId(subjectKey);
                if (workspaceId != null) return workspaceId;
            } catch (Exception ignored) {
            }
        }
        return subjectKey;
    }

    private String canonicalWorkspaceId(String subjectKey) {
        if (workspaces != null && workspaces.membership(subjectKey) != null) return subjectKey;
        if (conversations != null) {
            try {
                String workspaceId = conversations.workspaceId(subjectKey);
                if (workspaceId != null) return workspaceId;
            } catch (Exception ignored) {
            }
        }
        return subjectKey;
    }

    private MemoryRecord view(MemoryRecordData data, boolean canonical) {
        String content = data.content();
        if (canonical) {
            try {
                String fromFile = workspaceMemory.contentForMemoryId(canonicalWorkspaceId(data.subjectKey()),
                        data.id());
                if (fromFile != null && !fromFile.isBlank()) content = fromFile;
            } catch (Exception ignored) {
                // Database metadata remains readable even if the file is temporarily unavailable.
            }
        }
        return view(data, canonical, content);
    }

    private static MemoryRecord view(MemoryRecordData data, boolean canonical, String content) {
        return new MemoryRecord(data.id(), data.namespace(), data.subjectKey(), data.memoryType(),
                canonical ? content : data.content(), data.metadataJson(), data.importance(),
                data.createdAt(), data.updatedAt());
    }

    private void requireWorkspaceWriter(String workspaceId) {
        var workspace = workspaces.requireAccessible(workspaceId);
        var member = workspaces.membership(workspace.id());
        if (member == null || !member.canWrite()) {
            throw new IllegalArgumentException("current user cannot write workspace memory");
        }
    }

    private void authorize(String namespace, String subjectKey, boolean write) {
        if (workspaces == null) return;
        if (!"conversation".equals(namespace)) {
            throw new IllegalArgumentException("unsupported memory namespace; use workspace or user memory");
        }
        if (workspaces.membership(subjectKey) != null) {
            authorizeMembership(subjectKey, write);
            return;
        }
        String workspaceId = null;
        if (conversations != null) {
            try { workspaceId = conversations.workspaceId(subjectKey); }
            catch (Exception exception) {
                throw new IllegalArgumentException("cannot resolve memory workspace", exception);
            }
        }
        if (workspaceId == null) return;
        authorizeMembership(workspaceId, write);
    }

    private void authorizeMembership(String workspaceId, boolean write) {
        var member = workspaces.membership(workspaceId);
        if (member == null || (write && !member.canWrite())) {
            throw new IllegalArgumentException("current user cannot access workspace memory");
        }
    }
}
