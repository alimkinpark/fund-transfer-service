package com.alimkinpark.transfer.integration;

import com.alimkinpark.transfer.filter.RateLimitFilter;
import com.alimkinpark.transfer.FundTransferServiceApplication;
import com.alimkinpark.transfer.support.PostgresTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = FundTransferServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class RateLimitIntegrationTest {

    private static final String API_KEY = "rate-limit-test-key";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSupport::jdbcUrl);
        registry.add("spring.datasource.username", () -> PostgresTestSupport.DB_USER);
        registry.add("spring.datasource.password", () -> PostgresTestSupport.DB_PASSWORD);
        registry.add("app.security.api-keys", () -> API_KEY);
        registry.add("app.rate-limit.capacity", () -> "2");
        registry.add("app.rate-limit.refill-period", () -> "PT10M");
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    private ResponseEntity<String> post() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set("X-API-Key", API_KEY);
        headers.set("Idempotency-Key", "rl-" + UUID.randomUUID());
        String json = """
                {"senderAccountNumber":"1000000001","recipientAccountNumber":"1000000002","amount":1000.00,"currency":"IDR"}
                """;
        return rest.exchange("/api/v1/transfers", HttpMethod.POST, new HttpEntity<>(json, headers), String.class);
    }

    @Test
    void requestsBeyondCapacityReturn429WithRetryAfter() throws Exception {
        jdbc.update("DELETE FROM account_mutations");
        jdbc.update("DELETE FROM transfers");
        jdbc.update("UPDATE accounts SET balance = 5000000.00 WHERE account_number = '1000000001'");
        jdbc.update("UPDATE accounts SET balance = 2500000.00 WHERE account_number = '1000000002'");

        ResponseEntity<String> first = post();
        ResponseEntity<String> second = post();
        ResponseEntity<String> third = post();

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(third.getStatusCode()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
        assertThat(third.getHeaders().getFirst("Retry-After")).isNotBlank();
        assertThat(third.getHeaders().getFirst(RateLimitFilter.LIMIT_HEADER)).isEqualTo("2");
        assertThat(third.getHeaders().getFirst(RateLimitFilter.REMAINING_HEADER)).isEqualTo("0");

        JsonNode error = objectMapper.readTree(third.getBody());
        assertThat(error.get("code").asText()).isEqualTo("RATE_LIMIT_EXCEEDED");
        assertThat(error.get("status").asInt()).isEqualTo(429);

        // Only the two allowed requests reached the database.
        Integer transfers = jdbc.queryForObject("SELECT count(*) FROM transfers", Integer.class);
        assertThat(transfers).isEqualTo(2);
    }
}
