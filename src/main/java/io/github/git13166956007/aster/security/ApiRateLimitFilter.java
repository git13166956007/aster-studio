package io.github.git13166956007.aster.security;

import jakarta.servlet.Filter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletRequest;
import jakarta.servlet.ServletResponse;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

/** Applies per-tenant sliding-window API rate limiting when enabled. */
public final class ApiRateLimitFilter implements Filter {
    private final ApiRateLimiter rateLimiter;
    private final boolean enabled;

    public ApiRateLimitFilter(ApiRateLimiter rateLimiter, boolean enabled) {
        this.rateLimiter = rateLimiter;
        this.enabled = enabled;
    }

    @Override
    public void doFilter(ServletRequest request, ServletResponse response, FilterChain chain)
            throws IOException, ServletException {
        if (!enabled || rateLimiter == null) {
            chain.doFilter(request, response);
            return;
        }
        String tenantId = TenantContext.get();
        if (rateLimiter.tryAcquire(tenantId)) {
            chain.doFilter(request, response);
            return;
        }
        long retryAfter = rateLimiter.retryAfterSeconds(tenantId);
        HttpServletResponse httpResponse = (HttpServletResponse) response;
        httpResponse.setStatus(429);
        httpResponse.setHeader("Retry-After", Long.toString(retryAfter));
        httpResponse.setContentType("application/json");
        httpResponse.getWriter().write("{\"error\":\"rate limit exceeded\"}");
    }
}
