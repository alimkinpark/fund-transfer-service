package com.alimkinpark.transfer.filter;

import com.alimkinpark.transfer.service.TokenBucketRateLimiter;
import com.alimkinpark.transfer.config.RateLimitProperties;

import com.alimkinpark.transfer.filter.ApiKeyAuthFilter;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class RateLimitFilterTest {

    private final ObjectMapper objectMapper = new ObjectMapper().findAndRegisterModules();
    private final TokenBucketRateLimiter limiter = new TokenBucketRateLimiter(
            new RateLimitProperties(2, Duration.ofMinutes(1), 100));
    private final RateLimitFilter filter = new RateLimitFilter(limiter, objectMapper);

    private MockHttpServletRequest request(String clientId) {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/transfers");
        request.setAttribute(ApiKeyAuthFilter.ATTRIBUTE, clientId);
        return request;
    }

    @Test
    void setsLimitHeadersAndPassesAllowedRequest() throws Exception {
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request("key-0"), response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getHeader(RateLimitFilter.LIMIT_HEADER)).isEqualTo("2");
        assertThat(response.getHeader(RateLimitFilter.REMAINING_HEADER)).isEqualTo("1");
    }

    @Test
    void rejectedRequestReturns429WithRetryAfter() throws Exception {
        filter.doFilter(request("key-0"), new MockHttpServletResponse(), new MockFilterChain());
        filter.doFilter(request("key-0"), new MockHttpServletResponse(), new MockFilterChain());

        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();
        filter.doFilter(request("key-0"), response, chain);

        assertThat(chain.getRequest()).isNull();
        assertThat(response.getStatus()).isEqualTo(429);
        assertThat(response.getHeader("Retry-After")).isNotBlank();
        assertThat(Long.parseLong(response.getHeader("Retry-After"))).isPositive();
        JsonNode body = objectMapper.readTree(response.getContentAsString());
        assertThat(body.get("code").asText()).isEqualTo("RATE_LIMIT_EXCEEDED");
    }

    @Test
    void unauthenticatedRequestIsNotMetered() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/api/v1/transfers");
        MockHttpServletResponse response = new MockHttpServletResponse();
        MockFilterChain chain = new MockFilterChain();

        filter.doFilter(request, response, chain);

        assertThat(chain.getRequest()).isNotNull();
        assertThat(response.getHeader(RateLimitFilter.LIMIT_HEADER)).isNull();
    }
}
