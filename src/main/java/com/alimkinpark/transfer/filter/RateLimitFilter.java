package com.alimkinpark.transfer.filter;

import com.alimkinpark.transfer.service.TokenBucketRateLimiter;
import com.alimkinpark.transfer.filter.RateLimitFilter;

import com.alimkinpark.transfer.exception.ApiErrorCode;
import com.alimkinpark.transfer.dto.ErrorResponse;
import com.alimkinpark.transfer.filter.TraceIdFilter;
import com.alimkinpark.transfer.filter.ApiKeyAuthFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.time.Instant;

/**
 * Rate limit per authenticated API key. Must run after {@link ApiKeyAuthFilter}.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 20)
public class RateLimitFilter extends OncePerRequestFilter {

    public static final String LIMIT_HEADER = "X-RateLimit-Limit";
    public static final String REMAINING_HEADER = "X-RateLimit-Remaining";

    private final TokenBucketRateLimiter rateLimiter;
    private final ObjectMapper objectMapper;

    public RateLimitFilter(TokenBucketRateLimiter rateLimiter, ObjectMapper objectMapper) {
        this.rateLimiter = rateLimiter;
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        return !request.getRequestURI().startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        Object client = request.getAttribute(ApiKeyAuthFilter.ATTRIBUTE);
        if (client == null) {
            // Auth filter did not authenticate this request; nothing to meter.
            chain.doFilter(request, response);
            return;
        }
        TokenBucketRateLimiter.Decision decision = rateLimiter.tryConsume(client.toString());
        response.setHeader(LIMIT_HEADER, Long.toString(rateLimiter.capacity()));
        response.setHeader(REMAINING_HEADER, Long.toString(decision.remainingTokens()));
        if (!decision.allowed()) {
            long retryAfter = rateLimiter.retryAfterSeconds(decision.retryAfterNanos());
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter));
            ErrorResponse body = new ErrorResponse(
                    "urn:problem:fund-transfer:rate-limit-exceeded",
                    HttpStatus.TOO_MANY_REQUESTS.getReasonPhrase(),
                    HttpStatus.TOO_MANY_REQUESTS.value(),
                    ApiErrorCode.RATE_LIMIT_EXCEEDED.name(),
                    "Rate limit exceeded. Retry after " + retryAfter + " second(s)",
                    MDC.get(TraceIdFilter.MDC_KEY),
                    Instant.now(),
                    null);
            objectMapper.writeValue(response.getOutputStream(), body);
            return;
        }
        chain.doFilter(request, response);
    }
}
