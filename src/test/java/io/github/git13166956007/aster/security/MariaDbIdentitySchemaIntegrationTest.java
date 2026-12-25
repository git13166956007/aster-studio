package io.github.git13166956007.aster.security;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.memory.MariaDbMemoryStore;
import java.sql.DriverManager;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MariaDbIdentitySchemaIntegrationTest {
    private static String user() { return System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"); }
    private static String password() { return System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""); }

    @Test
    void exactTenantUserAndMemoryComparisons() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank());
        var store = new MariaDbApiKeyStore(url, user(), password(), new ObjectMapper());
        new MariaDbMemoryStore(url, user(), password());
        String suffix = UUID.randomUUID().toString();
        String tenant = "Acme-" + suffix;
        String identity = "Alice-" + suffix;
        store.registerUser(new Principal(identity, tenant, Set.of()));
        assertTrue(store.userExists(tenant, identity));
        assertFalse(store.userExists(tenant.toLowerCase(), identity));
        assertFalse(store.userExists(tenant, identity.toLowerCase()));
        assertFalse(store.userExists(tenant + " ", identity));
        assertFalse(store.userExists(tenant, identity + " "));
        String accented = "é-" + suffix;
        store.registerUser(new Principal(accented, tenant, Set.of()));
        assertFalse(store.userExists(tenant, "e-" + suffix));
        store.registerUser(new Principal(identity, accented, Set.of()));
        assertFalse(store.userExists("e-" + suffix, identity));
        try (var connection = DriverManager.getConnection(url, user(), password());
             var insert = connection.prepareStatement("INSERT INTO aster_memory (tenant_id,namespace,subject_key,memory_type,content) VALUES (?,?,?,'test','test')")) {
            insert.setString(1, tenant); insert.setString(2, "Space-" + suffix); insert.setString(3, identity);
            insert.executeUpdate();
            try (var query = connection.prepareStatement("SELECT COUNT(*) FROM aster_memory WHERE tenant_id=? AND namespace=? AND subject_key=?")) {
                query.setString(1, tenant); query.setString(2, "space-" + suffix); query.setString(3, identity);
                try (var rows = query.executeQuery()) { assertTrue(rows.next()); assertEquals(0, rows.getInt(1)); }
                query.setString(2, "Space-" + suffix); query.setString(3, identity.toLowerCase());
                try (var rows = query.executeQuery()) { assertTrue(rows.next()); assertEquals(0, rows.getInt(1)); }
                query.setString(3, identity + " ");
                try (var rows = query.executeQuery()) { assertTrue(rows.next()); assertEquals(0, rows.getInt(1)); }
            }
        }
    }

    @Test
    void legacyRowsAndDefaultsSurviveConcurrentMigration() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_IDENTITY_MIGRATION_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank(), "requires a disposable, empty migration database");
        try (var connection = DriverManager.getConnection(url, user(), password()); var statement = connection.createStatement()) {
            statement.execute("CREATE TABLE aster_user (tenant_id VARCHAR(128) NOT NULL DEFAULT 'default', "
                    + "user_id VARCHAR(128) NOT NULL, PRIMARY KEY (tenant_id,user_id)) "
                    + "ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_general_ci");
            statement.execute("INSERT INTO aster_user VALUES ('Acme','Alice')");
        }
        var executor = Executors.newFixedThreadPool(2);
        try {
            var first = executor.submit(() -> MariaDbIdentitySchema.ensure(url, user(), password(), "aster_user"));
            var second = executor.submit(() -> MariaDbIdentitySchema.ensure(url, user(), password(), "aster_user"));
            first.get(); second.get();
        } finally {
            executor.shutdownNow();
        }
        try (var connection = DriverManager.getConnection(url, user(), password()); var statement = connection.createStatement()) {
            statement.execute("INSERT INTO aster_user VALUES ('acme','Alice'),('Acme','alice'),('Acme ','Alice')");
            statement.execute("INSERT INTO aster_user (user_id) VALUES ('default-user')");
            try (var rows = statement.executeQuery("SELECT COUNT(*) FROM aster_user")) {
                assertTrue(rows.next()); assertEquals(5, rows.getInt(1));
            }
            try (var rows = statement.executeQuery("SELECT COLUMN_DEFAULT, COLLATION_NAME FROM information_schema.COLUMNS "
                    + "WHERE TABLE_SCHEMA=DATABASE() AND TABLE_NAME='aster_user' AND COLUMN_NAME='tenant_id'")) {
                assertTrue(rows.next()); assertEquals("'default'", rows.getString(1));
                assertEquals("utf8mb4_nopad_bin", rows.getString(2));
            }
            // A custom definition is not silently overwritten during automated migration.
            statement.execute("ALTER TABLE aster_user MODIFY user_id VARCHAR(127) CHARACTER SET utf8mb4 "
                    + "COLLATE utf8mb4_bin NOT NULL");
            assertThrows(IllegalStateException.class,
                    () -> MariaDbIdentitySchema.ensure(url, user(), password(), "aster_user"));
            statement.execute("ALTER TABLE aster_user MODIFY user_id VARCHAR(127) CHARACTER SET utf8mb4 "
                    + "COLLATE utf8mb4_nopad_bin NOT NULL");
            assertThrows(IllegalStateException.class,
                    () -> MariaDbIdentitySchema.ensure(url, user(), password(), "aster_user"));
        }
    }
}
