package io.github.git13166956007.aster.event;

import static org.junit.jupiter.api.Assertions.*;

import io.github.git13166956007.aster.security.TenantContext;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

class MariaDbEventJournalTenantIntegrationTest {
    @AfterEach void clear() { TenantContext.clear(); }

    @Test
    void sameEventIdIsIndependentAcrossTenants() throws Exception {
        String url = System.getenv("ASTER_TEST_MARIADB_URL");
        Assumptions.assumeTrue(url != null && !url.isBlank());
        var journal = new MariaDbEventJournal(url, System.getenv().getOrDefault("ASTER_TEST_MARIADB_USER", "root"),
                System.getenv().getOrDefault("ASTER_TEST_MARIADB_PASSWORD", ""), new ObjectMapper());
        String id = UUID.randomUUID().toString();
        TenantContext.set("journal-tenant-a");
        journal.append(new EventRecord(id, "test", "a", null, true, null, null, Instant.now()));
        TenantContext.set("journal-tenant-b");
        journal.append(new EventRecord(id, "test", "b", null, true, null, null, Instant.now()));
        assertEquals("b", journal.read().get(0).payload().toString().replace("\"", ""));
        TenantContext.set("journal-tenant-a");
        assertEquals("a", journal.read().get(0).payload().toString().replace("\"", ""));
    }
}
