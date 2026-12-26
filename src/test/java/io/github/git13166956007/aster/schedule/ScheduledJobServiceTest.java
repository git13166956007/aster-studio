package io.github.git13166956007.aster.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import io.github.git13166956007.aster.security.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class ScheduledJobServiceTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void validatesCronExpressionsAndIsolatesTenants() {
        assertThat(ScheduledJobService.normalizeCron("0 9 * * *")).isEqualTo("0 0 9 * * *");
        assertThat(ScheduledJobService.normalizeCron("0 30 8 * * MON-FRI")).isEqualTo("0 30 8 * * MON-FRI");
        assertThatThrownBy(() -> ScheduledJobService.normalizeCron("invalid cron"))
                .isInstanceOf(IllegalArgumentException.class);

        try (ScheduledJobService service = new ScheduledJobService(new InMemoryScheduledJobStore(), null, null, false)) {
            TenantContext.set("tenant-a");
            ScheduledJob job = service.create("daily check", "check health", "0 9 * * *", null, null, "chat", true);
            assertThat(service.list()).hasSize(1);

            TenantContext.set("tenant-b");
            assertThat(service.list()).isEmpty();
            assertThat(service.delete(job.id())).isFalse();

            TenantContext.set("tenant-a");
            ScheduledJob paused = service.update(job.id(), null, null, null, null, null, null, false);
            assertThat(paused.enabled()).isFalse();
            assertThat(service.delete(job.id())).isTrue();
            assertThat(service.list()).isEmpty();
        }
    }
}
