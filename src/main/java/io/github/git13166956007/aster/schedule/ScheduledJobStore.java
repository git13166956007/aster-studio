package io.github.git13166956007.aster.schedule;

import java.util.List;
import java.util.Optional;

public interface ScheduledJobStore {
    void save(ScheduledJob job);

    Optional<ScheduledJob> find(String tenantId, String id);

    List<ScheduledJob> list(String tenantId);

    List<ScheduledJob> listAll();

    boolean delete(String tenantId, String id);
}
