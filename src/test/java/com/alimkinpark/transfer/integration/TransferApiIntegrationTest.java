package com.alimkinpark.transfer.integration;

import com.alimkinpark.transfer.FundTransferServiceApplication;
import com.alimkinpark.transfer.support.PostgresTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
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
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(classes = FundTransferServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class TransferApiIntegrationTest {

    private static final String API_KEY = "integration-test-key";
    private static final String SECOND_API_KEY = "integration-test-key-2";
    private static final String ACC_BUDI = "1000000001";
    private static final String ACC_SITI = "1000000002";
    private static final String ACC_ANDI = "1000000003";
    private static final String ACC_FROZEN = "1000000004";

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSupport::jdbcUrl);
        registry.add("spring.datasource.username", () -> PostgresTestSupport.DB_USER);
        registry.add("spring.datasource.password", () -> PostgresTestSupport.DB_PASSWORD);
        registry.add("spring.datasource.hikari.maximum-pool-size", () -> "16");
        registry.add("app.security.api-keys", () -> API_KEY + "," + SECOND_API_KEY);
        registry.add("app.rate-limit.capacity", () -> "100000");
        registry.add("app.rate-limit.refill-period", () -> "PT1M");
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ObjectMapper objectMapper;

    @BeforeEach
    void resetData() {
        jdbc.update("DELETE FROM account_mutations");
        jdbc.update("DELETE FROM transfers");
        jdbc.update("""
                UPDATE accounts
                SET balance = CASE account_number
                        WHEN '1000000001' THEN 5000000.00
                        WHEN '1000000002' THEN 2500000.00
                        WHEN '1000000003' THEN 1000000.00
                        ELSE 500000.00
                    END,
                    status = CASE WHEN account_number = '1000000004' THEN 'FROZEN' ELSE 'ACTIVE' END,
                    updated_at = now()
                """);
    }

    // ---------- helpers ----------

    private String uniqueKey(String prefix) {
        return prefix + "-" + UUID.randomUUID();
    }

    private static String body(String sender, String recipient, String amount) {
        return """
                {
                  "senderAccountNumber": "%s",
                  "recipientAccountNumber": "%s",
                  "amount": %s,
                  "currency": "IDR",
                  "description": "Bayar kontrakan"
                }
                """.formatted(sender, recipient, amount);
    }

    private ResponseEntity<String> post(String apiKey, String idempotencyKey, String json) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (apiKey != null) {
            headers.set("X-API-Key", apiKey);
        }
        if (idempotencyKey != null) {
            headers.set("Idempotency-Key", idempotencyKey);
        }
        return rest.exchange("/api/v1/transfers", HttpMethod.POST, new HttpEntity<>(json, headers), String.class);
    }

    private ResponseEntity<String> post(String idempotencyKey, String json) {
        return post(API_KEY, idempotencyKey, json);
    }

    private JsonNode json(ResponseEntity<String> response) throws Exception {
        return objectMapper.readTree(response.getBody());
    }

    private BigDecimal balance(String accountNumber) {
        return jdbc.queryForObject("SELECT balance FROM accounts WHERE account_number = ?",
                BigDecimal.class, accountNumber);
    }

    private int count(String table) {
        Integer count = jdbc.queryForObject("SELECT count(*) FROM " + table, Integer.class);
        return count == null ? 0 : count;
    }

    // ---------- functional ----------

    @Test
    void transferCreatesRecordMutationsBalancesAndReturns201() throws Exception {
        ResponseEntity<String> response = post(uniqueKey("happy"), body(ACC_BUDI, ACC_SITI, "150000.00"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        JsonNode body = json(response);
        assertThat(body.get("transferId").asLong()).isPositive();
        assertThat(body.get("referenceNumber").asText()).startsWith("TRF-");
        assertThat(body.get("senderAccountNumber").asText()).isEqualTo(ACC_BUDI);
        assertThat(body.get("recipientAccountNumber").asText()).isEqualTo(ACC_SITI);
        assertThat(body.get("amount").decimalValue()).isEqualByComparingTo("150000.00");
        assertThat(body.get("currency").asText()).isEqualTo("IDR");
        assertThat(body.get("description").asText()).isEqualTo("Bayar kontrakan");
        assertThat(body.get("status").asText()).isEqualTo("COMPLETED");
        assertThat(body.get("createdAt").asText()).isNotBlank();
        assertThat(response.getHeaders().getFirst("Idempotent-Replayed")).isNull();
        assertThat(response.getHeaders().getFirst("X-Trace-Id")).isNotBlank();

        assertThat(balance(ACC_BUDI)).isEqualByComparingTo("4850000.00");
        assertThat(balance(ACC_SITI)).isEqualByComparingTo("2650000.00");
        assertThat(count("transfers")).isEqualTo(1);
        assertThat(count("account_mutations")).isEqualTo(2);
        List<String> entries = jdbc.queryForList(
                "SELECT entry_type FROM account_mutations ORDER BY entry_type", String.class);
        assertThat(entries).containsExactly("CREDIT", "DEBIT");
    }

    @Test
    void replayWithSameKeyAndPayloadReturns200WithoutSecondMutation() throws Exception {
        String key = uniqueKey("replay");
        String payload = body(ACC_BUDI, ACC_SITI, "150000.00");

        ResponseEntity<String> first = post(key, payload);
        ResponseEntity<String> second = post(key, payload);

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(second.getHeaders().getFirst("Idempotent-Replayed")).isEqualTo("true");
        assertThat(json(second).get("transferId").asLong()).isEqualTo(json(first).get("transferId").asLong());
        assertThat(json(second).get("referenceNumber").asText()).isEqualTo(json(first).get("referenceNumber").asText());

        assertThat(balance(ACC_BUDI)).isEqualByComparingTo("4850000.00");
        assertThat(balance(ACC_SITI)).isEqualByComparingTo("2650000.00");
        assertThat(count("transfers")).isEqualTo(1);
        assertThat(count("account_mutations")).isEqualTo(2);
    }

    @Test
    void replayIsInsensitiveToAmountScaleAndDescriptionWhitespace() throws Exception {
        String key = uniqueKey("replay-normalized");
        String first = """
                {"senderAccountNumber":"%s","recipientAccountNumber":"%s","amount":150000,"currency":"IDR","description":"  Bayar kontrakan  "}
                """.formatted(ACC_BUDI, ACC_SITI);
        String second = """
                {"senderAccountNumber":"%s","recipientAccountNumber":"%s","amount":150000.00,"currency":"IDR","description":"Bayar kontrakan"}
                """.formatted(ACC_BUDI, ACC_SITI);

        ResponseEntity<String> r1 = post(key, first);
        ResponseEntity<String> r2 = post(key, second);

        assertThat(r1.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(r2.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(r1).get("transferId").asLong()).isEqualTo(json(r2).get("transferId").asLong());
        assertThat(count("transfers")).isEqualTo(1);
    }

    @Test
    void reuseOfKeyWithDifferentPayloadReturns409AndDoesNotMutate() throws Exception {
        String key = uniqueKey("conflict");
        ResponseEntity<String> first = post(key, body(ACC_BUDI, ACC_SITI, "150000.00"));
        ResponseEntity<String> second = post(key, body(ACC_BUDI, ACC_SITI, "150001.00"));

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
        JsonNode error = json(second);
        assertThat(error.get("code").asText()).isEqualTo("IDEMPOTENCY_KEY_REUSED");
        assertThat(error.get("status").asInt()).isEqualTo(409);
        assertThat(error.get("type").asText()).isEqualTo("urn:problem:fund-transfer:idempotency-key-reused");
        assertThat(error.get("traceId").asText()).isNotBlank();

        assertThat(balance(ACC_BUDI)).isEqualByComparingTo("4850000.00");
        assertThat(count("transfers")).isEqualTo(1);
    }

    @Test
    void idempotencyKeysAreScopedPerApiClient() throws Exception {
        String key = uniqueKey("cross-key");
        ResponseEntity<String> first = post(API_KEY, key, body(ACC_BUDI, ACC_SITI, "1000.00"));
        ResponseEntity<String> second = post(SECOND_API_KEY, key, body(ACC_BUDI, ACC_SITI, "1000.00"));
        ResponseEntity<String> replay = post(SECOND_API_KEY, key, body(ACC_BUDI, ACC_SITI, "1000.00"));

        assertThat(first.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(second.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(replay.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(json(first).get("transferId").asLong())
                .isNotEqualTo(json(second).get("transferId").asLong());
        assertThat(count("transfers")).isEqualTo(2);
        assertThat(balance(ACC_BUDI)).isEqualByComparingTo("4998000.00");
    }

    @Test
    void insufficientFundsReturns422AndLeavesNoTrace() throws Exception {
        String key = uniqueKey("insufficient");
        ResponseEntity<String> response = post(key, body(ACC_ANDI, ACC_SITI, "1000000.01"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        JsonNode error = json(response);
        assertThat(error.get("code").asText()).isEqualTo("INSUFFICIENT_FUNDS");
        assertThat(balance(ACC_ANDI)).isEqualByComparingTo("1000000.00");
        assertThat(count("transfers")).isZero();
        assertThat(count("account_mutations")).isZero();

        // Failed attempt must not consume the idempotency key.
        ResponseEntity<String> retry = post(key, body(ACC_ANDI, ACC_SITI, "1000000.00"));
        assertThat(retry.getStatusCode()).isEqualTo(HttpStatus.CREATED);
        assertThat(balance(ACC_ANDI)).isEqualByComparingTo("0.00");
    }

    @Test
    void unknownAccountsReturn404() throws Exception {
        ResponseEntity<String> sender = post(uniqueKey("no-sender"), body("9999999999", ACC_SITI, "1000.00"));
        ResponseEntity<String> recipient = post(uniqueKey("no-recipient"), body(ACC_BUDI, "9999999999", "1000.00"));

        assertThat(sender.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(sender).get("code").asText()).isEqualTo("ACCOUNT_NOT_FOUND");
        assertThat(json(sender).get("detail").asText()).isEqualTo("Sender account not found");
        assertThat(recipient.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(json(recipient).get("detail").asText()).isEqualTo("Recipient account not found");
    }

    @Test
    void sameSenderAndRecipientReturns422() throws Exception {
        ResponseEntity<String> response = post(uniqueKey("same"), body(ACC_BUDI, ACC_BUDI, "1000.00"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(response).get("code").asText()).isEqualTo("SAME_ACCOUNT");
        assertThat(balance(ACC_BUDI)).isEqualByComparingTo("5000000.00");
    }

    @Test
    void frozenAccountReturns422() throws Exception {
        ResponseEntity<String> asSender = post(uniqueKey("frozen-s"), body(ACC_FROZEN, ACC_SITI, "1000.00"));
        ResponseEntity<String> asRecipient = post(uniqueKey("frozen-r"), body(ACC_BUDI, ACC_FROZEN, "1000.00"));

        assertThat(asSender.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(asSender).get("code").asText()).isEqualTo("ACCOUNT_NOT_ACTIVE");
        assertThat(asRecipient.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(asRecipient).get("code").asText()).isEqualTo("ACCOUNT_NOT_ACTIVE");
        assertThat(count("transfers")).isZero();
    }

    @Test
    void unsupportedCurrencyReturns422() throws Exception {
        String usd = """
                {"senderAccountNumber":"%s","recipientAccountNumber":"%s","amount":10.00,"currency":"USD"}
                """.formatted(ACC_BUDI, ACC_SITI);

        ResponseEntity<String> response = post(uniqueKey("usd"), usd);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(json(response).get("code").asText()).isEqualTo("CURRENCY_NOT_SUPPORTED");
    }

    @Test
    void validationErrorsReturn400() throws Exception {
        String invalid = """
                {"senderAccountNumber":"123","recipientAccountNumber":"1000000002","amount":0.001,"currency":"IDR"}
                """;

        ResponseEntity<String> response = post(uniqueKey("invalid"), invalid);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        JsonNode error = json(response);
        assertThat(error.get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(error.get("errors")).isNotEmpty();
    }

    @Test
    void missingApiKeyReturns401() throws Exception {
        ResponseEntity<String> response = post(null, uniqueKey("no-auth"),
                body(ACC_BUDI, ACC_SITI, "1000.00"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(json(response).get("code").asText()).isEqualTo("UNAUTHORIZED");
        assertThat(count("transfers")).isZero();
    }

    @Test
    void wrongApiKeyReturns401() throws Exception {
        ResponseEntity<String> response = post("wrong-key", uniqueKey("wrong-auth"),
                body(ACC_BUDI, ACC_SITI, "1000.00"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(json(response).get("code").asText()).isEqualTo("UNAUTHORIZED");
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        ResponseEntity<String> response = post(API_KEY, null, body(ACC_BUDI, ACC_SITI, "1000.00"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(json(response).get("code").asText()).isEqualTo("VALIDATION_FAILED");
        assertThat(count("transfers")).isZero();
    }

    // ---------- concurrency ----------

    private List<ResponseEntity<String>> runConcurrently(List<Callable<ResponseEntity<String>>> tasks)
            throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<ResponseEntity<String>>> futures = new ArrayList<>();
            for (Callable<ResponseEntity<String>> task : tasks) {
                futures.add(executor.submit(() -> {
                    start.await(5, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            start.countDown();
            List<ResponseEntity<String>> results = new ArrayList<>();
            for (Future<ResponseEntity<String>> future : futures) {
                results.add(future.get(60, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void parallelRequestsWithSameIdempotencyKeyApplyExactlyOnce() throws Exception {
        int parallelism = 12;
        String key = uniqueKey("parallel-same");
        String payload = body(ACC_BUDI, ACC_SITI, "150000.00");
        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < parallelism; i++) {
            tasks.add(() -> post(key, payload));
        }

        List<ResponseEntity<String>> responses = runConcurrently(tasks);

        long created = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.CREATED).count();
        long replayed = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.OK).count();
        assertThat(created).isEqualTo(1);
        assertThat(replayed).isEqualTo(parallelism - 1);

        List<Long> ids = new ArrayList<>();
        for (ResponseEntity<String> response : responses) {
            ids.add(json(response).get("transferId").asLong());
        }
        assertThat(ids).containsOnly(ids.get(0));

        assertThat(balance(ACC_BUDI)).isEqualByComparingTo("4850000.00");
        assertThat(balance(ACC_SITI)).isEqualByComparingTo("2650000.00");
        assertThat(count("transfers")).isEqualTo(1);
        assertThat(count("account_mutations")).isEqualTo(2);
    }

    @Test
    void parallelConflictingPayloadsForSameKeyYieldOneWinner() throws Exception {
        int parallelism = 8;
        String key = uniqueKey("parallel-conflict");
        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < parallelism; i++) {
            String amount = Integer.toString(1000 + i);
            tasks.add(() -> post(key, body(ACC_BUDI, ACC_SITI, amount)));
        }

        List<ResponseEntity<String>> responses = runConcurrently(tasks);

        long success = responses.stream()
                .filter(r -> r.getStatusCode() == HttpStatus.CREATED || r.getStatusCode() == HttpStatus.OK).count();
        long conflict = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.CONFLICT).count();
        assertThat(success).isEqualTo(1);
        assertThat(conflict).isEqualTo(parallelism - 1);
        assertThat(count("transfers")).isEqualTo(1);
        assertThat(count("account_mutations")).isEqualTo(2);
    }

    @Test
    void parallelDebitsNeverOverdrawAccount() throws Exception {
        // Azriansyah starts with 1,000,000. 20 parallel transfers of 100,000 -> exactly 10 must succeed.
        int attempts = 20;
        BigDecimal amount = new BigDecimal("100000.00");
        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < attempts; i++) {
            tasks.add(() -> post(uniqueKey("debit"), body(ACC_ANDI, ACC_SITI, "100000.00")));
        }

        List<ResponseEntity<String>> responses = runConcurrently(tasks);

        long created = responses.stream().filter(r -> r.getStatusCode() == HttpStatus.CREATED).count();
        long insufficient = responses.stream()
                .filter(r -> r.getStatusCode() == HttpStatus.UNPROCESSABLE_ENTITY)
                .filter(r -> {
                    try {
                        return "INSUFFICIENT_FUNDS".equals(json(r).get("code").asText());
                    } catch (Exception e) {
                        return false;
                    }
                })
                .count();
        assertThat(created).isEqualTo(10);
        assertThat(insufficient).isEqualTo(10);

        assertThat(balance(ACC_ANDI)).isEqualByComparingTo("0.00");
        assertThat(balance(ACC_SITI)).isEqualByComparingTo("3500000.00");
        assertThat(count("transfers")).isEqualTo(10);
        Integer negative = jdbc.queryForObject("SELECT count(*) FROM accounts WHERE balance < 0", Integer.class);
        assertThat(negative).isZero();
        Integer mismatchedMutations = jdbc.queryForObject("""
                SELECT count(*) FROM transfers t
                WHERE (SELECT COALESCE(sum(amount), 0) FROM account_mutations m
                       WHERE m.transfer_id = t.id AND m.entry_type = 'DEBIT') <> t.amount
                   OR (SELECT COALESCE(sum(amount), 0) FROM account_mutations m
                       WHERE m.transfer_id = t.id AND m.entry_type = 'CREDIT') <> t.amount
                """, Integer.class);
        assertThat(mismatchedMutations).isZero();
    }

    @Test
    void oppositeDirectionTransfersDoNotDeadlockAndConserveTotal() throws Exception {
        BigDecimal totalBefore = balance(ACC_BUDI).add(balance(ACC_SITI)).add(balance(ACC_ANDI));
        int rounds = 15;
        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < rounds; i++) {
            tasks.add(() -> post(uniqueKey("a-to-b"), body(ACC_BUDI, ACC_SITI, "1000.00")));
            tasks.add(() -> post(uniqueKey("b-to-a"), body(ACC_SITI, ACC_BUDI, "1000.00")));
            tasks.add(() -> post(uniqueKey("b-to-c"), body(ACC_SITI, ACC_ANDI, "500.00")));
            tasks.add(() -> post(uniqueKey("c-to-b"), body(ACC_ANDI, ACC_SITI, "500.00")));
        }

        List<ResponseEntity<String>> responses = runConcurrently(tasks);

        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED));
        BigDecimal totalAfter = balance(ACC_BUDI).add(balance(ACC_SITI)).add(balance(ACC_ANDI));
        assertThat(totalAfter).isEqualByComparingTo(totalBefore);
        assertThat(count("transfers")).isEqualTo(rounds * 4);
        assertThat(count("account_mutations")).isEqualTo(rounds * 8);
    }

    @Test
    void ledgerBalanceAfterMatchesAccountBalanceForEveryAccount() throws Exception {
        List<Callable<ResponseEntity<String>>> tasks = new ArrayList<>();
        for (int i = 0; i < 10; i++) {
            tasks.add(() -> post(uniqueKey("ledger"), body(ACC_BUDI, ACC_SITI, "25000.00")));
            tasks.add(() -> post(uniqueKey("ledger"), body(ACC_SITI, ACC_ANDI, "10000.00")));
        }
        List<ResponseEntity<String>> responses = runConcurrently(tasks);
        assertThat(responses).allSatisfy(r -> assertThat(r.getStatusCode()).isEqualTo(HttpStatus.CREATED));

        List<String> mismatches = jdbc.queryForList("""
                SELECT a.account_number
                FROM accounts a
                JOIN LATERAL (
                    SELECT m.balance_after
                    FROM account_mutations m
                    WHERE m.account_id = a.id
                    ORDER BY m.id DESC
                    LIMIT 1
                ) last_mutation ON true
                WHERE last_mutation.balance_after <> a.balance
                """, String.class);
        assertThat(mismatches).isEmpty();
    }
}
