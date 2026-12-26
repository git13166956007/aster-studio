package io.github.git13166956007.aster.security;

import java.io.IOException;
import java.util.Set;
import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Requires admin role for config-mutating and sensitive read endpoints.
 * Allows authenticated non-admin users to manage their own chats, conversations,
 * todos, run controls, and personal memory.
 */
public final class AdminAuthorizationFilter implements Filter {
    private static final Set<String> ADMIN_GET_PATHS = Set.of(
            "/api/v1/audit",
            "/api/v1/auth/api-keys",
            "/api/v1/plugins",
            "/api/v1/plugins/details"
    );
    private static final Set<String> USER_POST_PATHS = Set.of(
            "/api/v1/chat",
            "/api/v1/chat/stream",
            "/api/v1/conversations",
            "/api/v1/im/approval/callback"
    );
    private static final Set<String> USER_PUT_PATHS = Set.of(
            "/api/v1/users/me/memory",
            "/api/v1/users/me/memory/characters",
            "/api/v1/users/me/memory/range"
    );
    private static final Set<String> ADMIN_ACTIONS = Set.of(
            "POST", "PUT", "PATCH", "DELETE"
    );

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        HttpServletRequest httpRequest = (HttpServletRequest) request;

        if (!requiresAdmin(httpRequest)) {
            chain.doFilter(request, response);
            return;
        }

        Principal principal = SecurityContext.get();
        if (principal != null && principal.hasRole("admin")) {
            chain.doFilter(request, response);
            return;
        }

        HttpServletResponse httpResponse = (HttpServletResponse) response;
        httpResponse.setStatus(403);
        httpResponse.setContentType("application/json");
        httpResponse.getWriter().write("{\"error\":\"admin role required\"}");
    }

    private static boolean requiresAdmin(HttpServletRequest request) {
        String method = request.getMethod().toUpperCase();
        String path = normalizePath(request);

        if ("GET".equals(method)) {
            return ADMIN_GET_PATHS.contains(path);
        }
        if (!ADMIN_ACTIONS.contains(method)) {
            return false;
        }

        if ("POST".equals(method)) {
            if (USER_POST_PATHS.contains(path)) return false;
            if (path.matches("/api/v1/conversations/[^/]+/(fork|compact|attachments)")) return false;
            if (path.matches("/api/v1/conversations/[^/]+/messages/[^/]+/retry/stream")) return false;
            if (path.matches("/api/v1/conversations/[^/]+/todos")) return false;
            if (path.matches("/api/v1/runs/[^/]+/(approval|approval/stream|cancel|steer)")) return false;
            return true;
        }
        if ("PUT".equals(method)) {
            return !USER_PUT_PATHS.contains(path);
        }
        if ("PATCH".equals(method)) {
            if (path.matches("/api/v1/conversations/[^/]+")) return false;
            if (path.matches("/api/v1/conversations/[^/]+/todos/[^/]+")) return false;
            return true;
        }
        if ("DELETE".equals(method)) {
            if (path.matches("/api/v1/conversations/[^/]+")) return false;
            if (path.matches("/api/v1/conversations/[^/]+/todos/[^/]+")) return false;
            return true;
        }
        return true;
    }

    private static String normalizePath(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return uri;
    }
}
