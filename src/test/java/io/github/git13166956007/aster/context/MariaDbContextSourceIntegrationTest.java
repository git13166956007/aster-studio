package io.github.git13166956007.aster.context;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.agent.ToolCall;
import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MariaDbContextSourceIntegrationTest {
    @AfterEach void clear() { SecurityContext.clear(); }

    @Test
    void firstMessageNamesAnEmptyConversationWithoutOverwritingExplicitTitles() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        SecurityContext.set(new Principal("alice", "title-" + java.util.UUID.randomUUID(), Set.of()));
        var store = new MariaDbConversationStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        String id = store.open(null, "新会话");
        store.append(id, ChatMessage.user("项目第一个问题"));
        store.append(id, ChatMessage.user("后续问题"));
        assertEquals("项目第一个问题", store.list(10).stream().filter(item -> item.id().equals(id)).findFirst().orElseThrow().title());
        String renamed = store.open(null, "新会话");
        store.rename(renamed, "用户自定义标题");
        store.append(renamed, ChatMessage.user("内容"));
        assertEquals("用户自定义标题", store.list(10).stream().filter(item -> item.id().equals(renamed)).findFirst().orElseThrow().title());
    }

    @Test
    void conversationsStayBoundToTheirExplicitWorkspaceAcrossSelectionChanges(@org.junit.jupiter.api.io.TempDir java.nio.file.Path root)
            throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        SecurityContext.set(new Principal("alice", "workspace-" + java.util.UUID.randomUUID(), Set.of()));
        var workspaces = new io.github.git13166956007.aster.workspace.WorkspaceRegistry(
                new io.github.git13166956007.aster.workspace.InMemoryWorkspaceStore(), root.resolve("default").toString(),
                1000, 1000, false, 60, 1000, Set.of());
        var first = workspaces.create("One", root.resolve("one").toString(), true, true, false,
                null, null, null, null, Set.of(), "personal");
        var second = workspaces.create("Two", root.resolve("two").toString(), true, true, false,
                null, null, null, null, Set.of(), "personal");
        workspaces.activate(second.id());
        var store = new MariaDbConversationStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        var contexts = new ContextManager(store, 20, 1000, 500, workspaces);
        String conversation = contexts.createInWorkspace(first.id(), "新会话");
        assertEquals(conversation, contexts.open(conversation, "first question"));
        assertEquals(first.id(), contexts.workspaceId(conversation));
        assertEquals(second.id(), workspaces.active().id());
        SecurityContext.set(new Principal("bob", "workspace-other", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> contexts.createInWorkspace(first.id(), "foreign"));
        assertThrows(IllegalArgumentException.class, () -> contexts.replay(conversation));
    }

    @Test
    void retryBranchesAndVersionsSurviveStoreReconstruction() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        String tenant = "branch-" + java.util.UUID.randomUUID();
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var store = new MariaDbConversationStore(url, user, password);
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "source");
        String anchor = java.util.UUID.randomUUID().toString();
        store.append(id, ChatMessage.user("earlier question"));
        store.append(id, ChatMessage.assistant("earlier answer", List.of()));
        store.append(id, anchor, ChatMessage.user("retry question"));
        store.append(id, ChatMessage.assistant("old answer", List.of()));
        store.append(id, ChatMessage.user("later question"));
        var first = context.createRetryBranch(id, anchor);
        assertEquals(List.of("earlier question", "earlier answer", "retry question"),
                store.replay(first.conversationId()).stream().map(ChatMessage::content).toList());
        store.append(first.conversationId(), ChatMessage.assistant("new answer", List.of()));
        var reconstructed = new MariaDbConversationStore(url, user, password);
        var restored = new ContextManager(reconstructed, 20, 1000);
        var second = restored.createRetryBranch(first.conversationId(), first.questionEventId());
        var versions = restored.retryVersions(id, anchor);
        assertEquals(3, versions.size());
        assertTrue(versions.contains(new ConversationStore.RetryVersion(id, anchor)));
        assertTrue(versions.contains(new ConversationStore.RetryVersion(first.conversationId(), first.questionEventId())));
        assertTrue(versions.contains(new ConversationStore.RetryVersion(second.conversationId(), second.questionEventId())));
        assertEquals(versions, restored.retryVersions(first.conversationId(), first.questionEventId()));
        assertEquals(5, reconstructed.replay(id).size());
        String requestId = java.util.UUID.randomUUID().toString();
        var once = restored.createRetryBranch(id, anchor, requestId);
        var duplicate = restored.createRetryBranch(id, anchor, requestId);
        assertEquals(once.conversationId(), duplicate.conversationId());
        assertEquals(once.questionEventId(), duplicate.questionEventId());
        assertTrue(reconstructed.delete(id));
        var remaining = restored.retryVersions(first.conversationId(), first.questionEventId());
        assertEquals(3, remaining.size());
        assertTrue(remaining.stream().noneMatch(version -> version.conversationId().equals(id)));
        SecurityContext.set(new Principal("bob", tenant + "-other", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> restored.retryVersions(id, anchor));
    }

    @Test
    void anchoredForkDoesNotCopyLaterMessagesOrLaterSummaries() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        var store = new MariaDbConversationStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        String tenant = "retry-" + java.util.UUID.randomUUID();
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "source");
        String first = java.util.UUID.randomUUID().toString();
        String assistant = java.util.UUID.randomUUID().toString();
        String anchor = java.util.UUID.randomUUID().toString();
        store.append(id, first, ChatMessage.user("earlier question"));
        store.append(id, assistant, ChatMessage.assistant("earlier answer", List.of()));
        store.saveSummary(id, new ConversationSummary("earlier summary", 2));
        store.append(id, anchor, ChatMessage.user("question to retry"));
        store.append(id, ChatMessage.assistant("old answer", List.of()));
        store.append(id, ChatMessage.user("later question"));
        store.saveSummary(id, new ConversationSummary("later summary", 5));

        int before = store.list(100).size();
        assertThrows(IllegalArgumentException.class, () -> context.forkBeforeUserMessage(id, assistant, "invalid"));
        assertEquals(before, store.list(100).size());
        var fork = context.forkBeforeUserMessage(id, anchor, "retry");
        assertEquals("question to retry", fork.question().content());
        assertEquals(List.of("earlier question", "earlier answer"), store.replay(fork.conversationId()).stream()
                .map(ChatMessage::content).toList());
        assertEquals(new ConversationSummary("earlier summary", 2), store.loadSummary(fork.conversationId()));
        assertEquals(5, store.replay(id).size());
        SecurityContext.set(new Principal("bob", tenant + "-other", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> context.forkBeforeUserMessage(id, anchor, "foreign"));
    }

    @Test
    void forkCopiesPagedHistoryAndRejectsStaleWorkspaceIdentity() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        var store = new MariaDbConversationStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        SecurityContext.set(new Principal("alice", "fork-" + java.util.UUID.randomUUID(), Set.of()));
        String source = store.open(null, "source");
        for (int i = 0; i < 35; i++) store.append(source, ChatMessage.user("message " + i));
        store.saveSummary(source, new ConversationSummary("handoff", 35));
        var oldIdentity = store.sourceIdentity(source);
        store.bindWorkspace(source, "workspace-a");
        int before = store.list(100).size();
        assertThrows(IllegalStateException.class, () -> store.fork(source, "stale", oldIdentity));
        assertEquals(before, store.list(100).size());
        String fork = store.fork(source, "fork", store.sourceIdentity(source));
        assertEquals("workspace-a", store.workspaceId(fork));
        assertEquals(store.load(source, 100).stream().map(ChatMessage::content).toList(),
                store.load(fork, 100).stream().map(ChatMessage::content).toList());
        assertEquals(store.loadSummary(source), store.loadSummary(fork));
        assertEquals(37, store.eventLog().read(fork).size());
    }

    @Test
    void summaryProjectionUsesCoverageAndCompactionChecksIdentityAtomically() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        var store = new MariaDbConversationStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        SecurityContext.set(new Principal("alice", "summary-tenant", Set.of()));
        String id = store.open(null, "summary");
        for (int count = 30; count >= 1; count--) store.saveSummary(id, new ConversationSummary("summary-" + count, count));
        assertEquals(new ConversationSummary("summary-30", 30), store.loadSummary(id));
        var identity = store.sourceIdentity(id);
        assertFalse(store.saveSummaryIfNewer(id, new ConversationSummary("stale", 29), identity));
        store.bindWorkspace(id, "new-workspace");
        assertThrows(IllegalStateException.class,
                () -> store.saveSummaryIfNewer(id, new ConversationSummary("wrong workspace", 31), identity));
        assertEquals(new ConversationSummary("summary-30", 30), store.loadSummary(id));
        assertTrue(store.saveSummaryIfNewer(id, new ConversationSummary("new", 31), store.sourceIdentity(id)));
        assertEquals("new", store.loadSummary(id).content());
    }

    @Test
    void pagedSourcesRespectTenantAndDeletion() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        var store = new MariaDbConversationStore(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""));
        SecurityContext.set(new Principal("alice", "source-tenant-a", Set.of()));
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "paged source");
        for (int i = 0; i < 35; i++) context.append(id, ChatMessage.user("message " + i));
        context.append(id, ChatMessage.assistant(null, List.of(new ToolCall("call", "read",
                new ObjectMapper().createObjectNode().put("path", "tenant-source-needle")))));
        context.append(id, ChatMessage.tool("call", "tool-result"));
        var search = context.searchSource(id, "tenant-source-needle", 10);
        assertEquals(1, search.size());
        assertEquals(35, search.get(0).get("messageIndex"));
        assertTrue(context.readSourcePage(id, 35, "toolArguments", 0, 0, 100).content().contains("tenant-source-needle"));
        assertTrue(context.readSourcePage(id, 36, "content", 0, 0, 100).relatedMessageIndexes().contains(35));
        SecurityContext.set(new Principal("alice", "source-tenant-b", Set.of()));
        assertThrows(IllegalArgumentException.class, () -> context.searchSource(id, "tenant-source-needle", 10));
        assertThrows(IllegalArgumentException.class, () -> context.readSourcePage(id, 35, "content", 0, 0, 100));
        SecurityContext.set(new Principal("alice", "source-tenant-a", Set.of()));
        assertTrue(store.delete(id));
        assertThrows(IllegalArgumentException.class, () -> context.searchSource(id, "tenant-source-needle", 10));
    }

    @Test
    void identicalEventIdsRemainIndependentAcrossTenants() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        var log = new io.github.git13166956007.aster.session.event.MariaDbSessionEventLog(url,
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""), new ObjectMapper());
        String session = java.util.UUID.randomUUID().toString();
        String event = java.util.UUID.randomUUID().toString();
        var payload = new ObjectMapper().createObjectNode().put("content", "identical");
        SecurityContext.set(new Principal("alice", "event-tenant-a", Set.of()));
        log.append(session, event, io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE, payload);
        SecurityContext.set(new Principal("bob", "event-tenant-b", Set.of()));
        log.append(session, event, io.github.git13166956007.aster.session.event.SessionEventTypes.USER_MESSAGE, payload);
        assertEquals(1, log.read(session).size());
        SecurityContext.set(new Principal("alice", "event-tenant-a", Set.of()));
        assertEquals(1, log.read(session).size());
    }

    @Test
    void legacyGlobalEventPrimaryKeyMigratesWithoutLosingData() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_MIGRATION_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable migration database URL not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        String session = java.util.UUID.randomUUID().toString();
        String event = java.util.UUID.randomUUID().toString();
        try (var connection = java.sql.DriverManager.getConnection(url, user, password);
             var create = connection.createStatement()) {
            create.execute("CREATE TABLE aster_session_event (id CHAR(36) NOT NULL PRIMARY KEY, "
                    + "session_id CHAR(36) NOT NULL, sequence_no BIGINT NOT NULL, occurred_at TIMESTAMP(3) NOT NULL, "
                    + "event_type VARCHAR(128) NOT NULL, payload_json LONGTEXT NOT NULL, "
                    + "tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                    + "UNIQUE KEY uq_aster_session_event_sequence (session_id,tenant_id,sequence_no)) ENGINE=InnoDB");
            try (var insert = connection.prepareStatement("INSERT INTO aster_session_event VALUES (?,?,1,NOW(3),?,?,?)")) {
                insert.setString(1, event); insert.setString(2, session);
                insert.setString(3, "user_message"); insert.setString(4, "{}"); insert.setString(5, "legacy-a");
                insert.executeUpdate();
            }
        }
        var log = new io.github.git13166956007.aster.session.event.MariaDbSessionEventLog(url, user, password, new ObjectMapper());
        SecurityContext.set(new Principal("alice", "legacy-a", Set.of()));
        assertEquals(1, log.read(session).size());
        SecurityContext.set(new Principal("bob", "legacy-b", Set.of()));
        log.append(session, event, "user_message", new ObjectMapper().createObjectNode());
        assertEquals(1, log.read(session).size());
    }

    @Test
    void retentionRetiresConversationAndPreventsIdReuse() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "disposable MariaDB URL not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        SecurityContext.set(new Principal("alice", "retire-tenant", Set.of()));
        var store = new MariaDbConversationStore(url, user, password);
        new io.github.git13166956007.aster.memory.MariaDbMemoryStore(url, user, password);
        new io.github.git13166956007.aster.run.MariaDbRunStore(url, user, password);
        new io.github.git13166956007.aster.event.MariaDbEventJournal(url, user, password, new ObjectMapper());
        String id = store.open(null, "old title", "workspace-a");
        store.append(id, ChatMessage.user("old private content"));
        try (var connection = java.sql.DriverManager.getConnection(url, user, password);
             var statement = connection.prepareStatement(
                     "UPDATE aster_conversation SET updated_at=DATE_SUB(NOW(), INTERVAL 3 DAY) WHERE id=?")) {
            statement.setString(1, id);
            statement.executeUpdate();
        }
        var retention = new io.github.git13166956007.aster.maintenance.RetentionService(url, user, password);
        retention.cleanup("retire-tenant", java.time.Duration.ofDays(1), java.time.Duration.ofDays(1),
                java.time.Duration.ofDays(1));
        assertFalse(store.sourceExists(id));
        assertTrue(store.eventLog().read(id).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> store.open(id, "new", "workspace-b"));
        assertThrows(IllegalArgumentException.class, () -> store.append(id, ChatMessage.user("late write")));
        assertThrows(IllegalArgumentException.class, () -> store.rename(id, "late rename"));
        try (var connection = java.sql.DriverManager.getConnection(url, user, password);
             var query = connection.prepareStatement("SELECT title, retired FROM aster_conversation WHERE id=?")) {
            query.setString(1, id);
            try (var rows = query.executeQuery()) {
                assertTrue(rows.next());
                assertTrue(rows.getBoolean("retired"));
                assertEquals("", rows.getString("title"));
            }
        }
    }
}
