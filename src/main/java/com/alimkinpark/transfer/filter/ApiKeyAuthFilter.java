package com.alimkinpark.transfer.filter;

import com.alimkinpark.transfer.config.ApiKeyProperties;
import com.alimkinpark.transfer.filter.ApiKeyAuthFilter;

import com.alimkinpark.transfer.exception.ApiErrorCode;
import com.alimkinpark.transfer.dto.ErrorResponse;
import com.alimkinpark.transfer.filter.TraceIdFilter;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.List;

/**
 * Authenticates {@code /api/**} requests with an {@code X-API-Key} header using constant-time
 * comparison. Health and actuator endpoints stay public for container probes.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
public class ApiKeyAuthFilter extends OncePerRequestFilter {

    public static final String HEADER = "X-API-Key";
    public static final String ATTRIBUTE = "apiKeyId";

    private final List<byte[]> keyDigests;
    private final ObjectMapper objectMapper;

    public ApiKeyAuthFilter(ApiKeyProperties properties, ObjectMapper objectMapper) {
        this.keyDigests = properties.apiKeys().stream().map(ApiKeyAuthFilter::sha256).toList();
        this.objectMapper = objectMapper;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String provided = request.getHeader(HEADER);
        int matched = -1;
        if (provided != null && !provided.isBlank()) {
            byte[] presented = sha256(provided);
            // Compare against every configured key to keep timing independent of match position.
            for (int i = 0; i < keyDigests.size(); i++) {
                if (MessageDigest.isEqual(presented, keyDigests.get(i))) {
                    matched = i;
                }
            }
        }
        if (matched < 0) {
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
            response.setHeader("WWW-Authenticate", "ApiKey header=\"" + HEADER + "\"");
            ErrorResponse body = new ErrorResponse(
                    "urn:problem:fund-transfer:unauthorized",
                    HttpStatus.UNAUTHORIZED.getReasonPhrase(),
                    HttpStatus.UNAUTHORIZED.value(),
                    ApiErrorCode.UNAUTHORIZED.name(),
                    "Missing or invalid API key",
                    MDC.get(TraceIdFilter.MDC_KEY),
                    Instant.now(),
                    null);
            objectMapper.writeValue(response.getOutputStream(), body);
            return;
        }
        // Opaque identifier for the key; the raw secret never reaches logs or rate-limit keys.
        request.setAttribute(ATTRIBUTE, "key-" + matched);
        chain.doFilter(request, response);
    }

    private static byte[] sha256(String value) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
