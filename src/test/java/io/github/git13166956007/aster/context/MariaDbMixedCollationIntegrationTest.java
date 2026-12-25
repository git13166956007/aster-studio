package io.github.git13166956007.aster.context;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.agent.ChatMessage;
import io.github.git13166956007.aster.security.Principal;
import io.github.git13166956007.aster.security.SecurityContext;
import io.github.git13166956007.aster.session.event.SessionEventTypes;
import java.sql.DriverManager;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/** Requires a dedicated disposable database: this test changes table column collations. */
class MariaDbMixedCollationIntegrationTest {
    @AfterEach void clearSecurityContext() { SecurityContext.clear(); }

    @Test
    void replayForkAndCompactionSupportLegacyMixedCollationsWithoutCrossTenantEvents() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_COLLATION_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "dedicated disposable collation database not configured");
        String user = System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root");
        String password = System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", "");
        var store = new MariaDbConversationStore(url, user, password);
        try (var connection = DriverManager.getConnection(url, user, password);
             var statement = connection.createStatement()) {
            statement.execute("ALTER TABLE aster_conversation MODIFY id CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_unicode_ci NOT NULL");
            statement.execute("ALTER TABLE aster_session_event MODIFY session_id CHAR(36) CHARACTER SET utf8mb4 COLLATE utf8mb4_general_ci NOT NULL");
        }

        String tenant = "collation-tenant-A";
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        var context = new ContextManager(store, 20, 1000);
        String id = context.open(null, "mixed collation");
        context.append(id, ChatMessage.user("kept message"));
        try (var connection = DriverManager.getConnection(url, user, password);
             var query = connection.prepareStatement("SELECT e.id FROM aster_session_event e "
                     + "JOIN aster_conversation c ON e.session_id=c.id WHERE c.id=?")) {
            query.setString(1, id);
            var failure = assertThrows(java.sql.SQLException.class, query::executeQuery);
            assertEquals(1267, failure.getErrorCode());
        }
        var identity = store.sourceIdentity(id);
        assertNotNull(identity);
        assertEquals(List.of("kept message"), context.replay(id).stream().map(ChatMessage::content).toList());

        // A different tenant can have events for the same session ID; these must never affect identity.
        SecurityContext.set(new Principal("bob", "collation-tenant-a", Set.of()));
        store.eventLog().append(id, SessionEventTypes.DELETED, new ObjectMapper().createObjectNode());
        assertNull(store.sourceIdentity(id));
        assertThrows(IllegalArgumentException.class, () -> context.replay(id));
        SecurityContext.set(new Principal("alice", tenant, Set.of()));
        assertEquals(identity, store.sourceIdentity(id));
        assertTrue(store.saveSummaryIfNewer(id, new ConversationSummary("summary", 1), identity));
        String fork = store.fork(id, "fork", store.sourceIdentity(id));
        assertEquals(List.of("kept message"), context.replay(fork).stream().map(ChatMessage::content).toList());
        assertEquals(new ConversationSummary("summary", 1), store.loadSummary(fork));
        assertTrue(store.delete(id));
        assertNull(store.sourceIdentity(id));
    }
}
