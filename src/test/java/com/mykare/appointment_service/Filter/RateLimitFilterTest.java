package com.mykare.appointment_service.Filter;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mykare.appointment_service.Config.RateLimitProperties;
import com.mykare.appointment_service.Service.Implementation.TokenBucketRateLimiter;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void returns429AndRetryHeadersWhenClientExhaustsBucket() throws Exception {
        RateLimitProperties properties = new RateLimitProperties();
        properties.setCapacity(1);
        properties.setRefillTokens(1);
        properties.setRefillPeriod(Duration.ofMinutes(1));
        RateLimitFilter filter = new RateLimitFilter(
                new TokenBucketRateLimiter(properties), properties, new ObjectMapper().findAndRegisterModules());
        AtomicInteger calls = new AtomicInteger();

        MockHttpServletRequest firstRequest = apiRequest();
        MockHttpServletResponse firstResponse = new MockHttpServletResponse();
        filter.doFilter(firstRequest, firstResponse, (request, response) -> calls.incrementAndGet());

        MockHttpServletResponse secondResponse = new MockHttpServletResponse();
        filter.doFilter(apiRequest(), secondResponse, (request, response) -> calls.incrementAndGet());

        assertThat(calls).hasValue(1);
        assertThat(firstResponse.getHeader("X-RateLimit-Remaining")).isEqualTo("0");
        assertThat(secondResponse.getStatus()).isEqualTo(429);
        assertThat(secondResponse.getHeader("Retry-After")).isEqualTo("60");
        assertThat(secondResponse.getContentAsString()).contains("Rate limit exceeded");
    }

    private MockHttpServletRequest apiRequest() {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/v1/appointments");
        request.setRemoteAddr("192.0.2.10");
        return request;
    }
}
