package io.github.git13166956007.aster.security;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class ApiRateLimitFilterTest {
    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    @Test
    void enforcesPerTenantLimitAndReturns429WithRetryAfter() throws Exception {
        ApiRateLimitFilter filter = new ApiRateLimitFilter(new ApiRateLimiter(2, 60), true);
        TenantContext.set("tenant-a");

        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/health"), res,
                    (req, r) -> res.setStatus(200));
            assertThat(res.getStatus()).isEqualTo(200);
        }

        MockHttpServletResponse blocked = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/health"), blocked,
                (req, r) -> blocked.setStatus(200));
        assertThat(blocked.getStatus()).isEqualTo(429);
        assertThat(blocked.getHeader("Retry-After")).isNotBlank();

        // Different tenant has its own independent quota.
        TenantContext.set("tenant-b");
        MockHttpServletResponse otherTenant = new MockHttpServletResponse();
        filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/health"), otherTenant,
                (req, r) -> otherTenant.setStatus(200));
        assertThat(otherTenant.getStatus()).isEqualTo(200);
    }

    @Test
    void bypassesWhenDisabled() throws Exception {
        ApiRateLimitFilter filter = new ApiRateLimitFilter(new ApiRateLimiter(1, 60), false);
        TenantContext.set("tenant-a");
        for (int i = 0; i < 3; i++) {
            MockHttpServletResponse res = new MockHttpServletResponse();
            filter.doFilter(new MockHttpServletRequest("GET", "/api/v1/health"), res,
                    (req, r) -> res.setStatus(200));
            assertThat(res.getStatus()).isEqualTo(200);
        }
    }
}
