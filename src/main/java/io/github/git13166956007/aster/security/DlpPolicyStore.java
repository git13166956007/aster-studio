package io.github.git13166956007.aster.security;

public interface DlpPolicyStore {
    DlpPolicy find(String tenantId);

    void save(DlpPolicy policy);
}
