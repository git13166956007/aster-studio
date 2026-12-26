package io.github.git13166956007.aster.security;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class RbacAuthorizationFilterTest {
    private final AdminAuthorizationFilter filter = new AdminAuthorizationFilter();

    @AfterEach
    void cleanup() {
        SecurityContext.clear();
    }

    @Test
    void auditorCanReadAuditAndQuotaBreakdownButCannotMutateAdminEndpoints() throws Exception {
        SecurityContext.set(new Principal("aud1", "acme", Set.of("auditor")));

        assertEquals(200, invoke("GET", "/api/v1/audit"));
        assertEquals(200, invoke("GET", "/api/v1/audit/export"));
        assertEquals(200, invoke("GET", "/api/v1/quotas/breakdown"));
        assertEquals(403, invoke("GET", "/api/v1/auth/users"));
        assertEquals(403, invoke("PUT", "/api/v1/dlp/policy"));
    }

    @Test
    void tenantAdminPassesAdminEndpointsAndUserCanPatchVisibility() throws Exception {
        SecurityContext.set(new Principal("ta1", "acme", Set.of("tenant_admin")));
        assertEquals(200, invoke("GET", "/api/v1/auth/users"));
        assertEquals(200, invoke("PUT", "/api/v1/dlp/policy"));
        assertEquals(200, invoke("PUT", "/api/v1/quotas/users/alice"));

        SecurityContext.set(new Principal("alice", "acme", Set.of("user")));
        assertEquals(200, invoke("PATCH", "/api/v1/conversations/abc-123/visibility"));
        assertEquals(403, invoke("GET", "/api/v1/audit"));
        assertEquals(403, invoke("PUT", "/api/v1/quotas/workspaces/ws1"));
    }

    private int invoke(String method, String path) throws Exception {
        MockHttpServletRequest req = new MockHttpServletRequest(method, path);
        MockHttpServletResponse res = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(req, res, chain);
        return res.getStatus();
    }
}
