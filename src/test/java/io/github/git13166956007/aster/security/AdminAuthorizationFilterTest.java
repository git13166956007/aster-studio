package io.github.git13166956007.aster.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class AdminAuthorizationFilterTest {
    private final AdminAuthorizationFilter filter = new AdminAuthorizationFilter();

    @AfterEach
    void tearDown() {
        SecurityContext.clear();
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /api/v1/plugins/load",
        "POST, /api/v1/plugins/reload",
        "POST, /api/v1/plugins/unload",
        "GET, /api/v1/plugins",
        "GET, /api/v1/plugins/details",
        "GET, /api/v1/audit",
        "POST, /api/v1/models",
        "POST, /api/v1/tools",
        "POST, /api/v1/mcp/servers",
        "POST, /api/v1/workspaces"
    })
    void deniesNonAdminOnAdminEndpoints(String method, String path) throws Exception {
        SecurityContext.set(new Principal("user-1", "tenant-a", Set.of("user")));
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> response.setStatus(200));

        assertThat(response.getStatus()).isEqualTo(403);
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /api/v1/chat",
        "POST, /api/v1/chat/stream",
        "POST, /api/v1/conversations",
        "PATCH, /api/v1/conversations/c1",
        "DELETE, /api/v1/conversations/c1",
        "POST, /api/v1/conversations/c1/fork",
        "POST, /api/v1/conversations/c1/compact",
        "POST, /api/v1/conversations/c1/attachments",
        "POST, /api/v1/conversations/c1/todos",
        "PATCH, /api/v1/conversations/c1/todos/t1",
        "DELETE, /api/v1/conversations/c1/todos/t1",
        "POST, /api/v1/conversations/c1/messages/e1/retry/stream",
        "POST, /api/v1/runs/r1/approval",
        "POST, /api/v1/runs/r1/approval/stream",
        "POST, /api/v1/runs/r1/cancel",
        "POST, /api/v1/runs/r1/steer",
        "PUT, /api/v1/users/me/memory",
        "PUT, /api/v1/users/me/memory/characters",
        "PUT, /api/v1/users/me/memory/range"
    })
    void allowsNonAdminOnUserScopedMutations(String method, String path) throws Exception {
        SecurityContext.set(new Principal("user-1", "tenant-a", Set.of("user")));
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> response.setStatus(200));

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @ParameterizedTest
    @CsvSource({
        "POST, /api/v1/plugins/load",
        "GET, /api/v1/audit",
        "GET, /api/v1/plugins/details",
        "POST, /api/v1/models"
    })
    void allowsAdminOnAdminEndpoints(String method, String path) throws Exception {
        SecurityContext.set(new Principal("admin-1", "default", Set.of("admin")));
        MockHttpServletRequest request = new MockHttpServletRequest(method, path);
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> response.setStatus(200));

        assertThat(response.getStatus()).isEqualTo(200);
    }

    @Test
    void normalizesContextPathBeforeMatching() throws Exception {
        SecurityContext.set(new Principal("user-1", "tenant-a", Set.of("user")));
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/ctx/api/v1/plugins/load");
        request.setContextPath("/ctx");
        MockHttpServletResponse response = new MockHttpServletResponse();

        filter.doFilter(request, response, (req, res) -> response.setStatus(200));

        assertThat(response.getStatus()).isEqualTo(403);
    }
}
