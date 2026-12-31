package com.alimkinpark.transfer.integration;

import com.alimkinpark.transfer.FundTransferServiceApplication;
import com.alimkinpark.transfer.support.PostgresTestSupport;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Verifies that the OpenAPI document is generated from the controller and DTO annotations.
 */
@SpringBootTest(classes = FundTransferServiceApplication.class,
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class OpenApiIntegrationTest {

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", PostgresTestSupport::jdbcUrl);
        registry.add("spring.datasource.username", () -> PostgresTestSupport.DB_USER);
        registry.add("spring.datasource.password", () -> PostgresTestSupport.DB_PASSWORD);
        registry.add("app.security.api-keys", () -> "openapi-test-key");
    }

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper objectMapper;

    @Test
    void apiDocsDescribeTheTransferEndpoint() throws Exception {
        ResponseEntity<String> response = rest.getForEntity("/v3/api-docs", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);

        JsonNode doc = objectMapper.readTree(response.getBody());
        assertThat(doc.get("openapi").asText()).startsWith("3.");
        assertThat(doc.at("/info/title").asText()).isEqualTo("Fund Transfer Service API");
        assertThat(doc.at("/info/version").asText()).isEqualTo("1.0.0");

        JsonNode apiKey = doc.at("/components/securitySchemes/ApiKeyAuth");
        assertThat(apiKey.get("type").asText()).isEqualTo("apiKey");
        assertThat(apiKey.get("in").asText()).isEqualTo("header");
        assertThat(apiKey.get("name").asText()).isEqualTo("X-API-Key");
        assertThat(doc.get("security")).isNotEmpty();

        JsonNode operation = doc.at("/paths/~1api~1v1~1transfers/post");
        assertThat(operation.isMissingNode()).isFalse();
        assertThat(operation.get("operationId").asText()).isEqualTo("createTransfer");

        Set<String> responseCodes = textFields(operation.get("responses"));
        assertThat(responseCodes).contains("200", "201", "400", "401", "404", "409", "415", "422", "429", "500");

        List<String> headerParams = new java.util.ArrayList<>();
        operation.get("parameters").forEach(p -> {
            if ("header".equals(p.get("in").asText())) {
                headerParams.add(p.get("name").asText());
                assertThat(p.get("required").asBoolean()).isTrue();
            }
        });
        assertThat(headerParams).containsExactly("Idempotency-Key");

        assertThat(operation.at("/requestBody/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/TransferRequest");
        assertThat(operation.at("/responses/201/content/application~1json/schema/$ref").asText())
                .isEqualTo("#/components/schemas/TransferResponse");
        assertThat(operation.at("/responses/201/headers/X-Trace-Id").isMissingNode()).isFalse();
        assertThat(operation.at("/responses/200/headers/Idempotent-Replayed").isMissingNode()).isFalse();
        assertThat(operation.at("/responses/429/headers/Retry-After").isMissingNode()).isFalse();
        assertThat(operation.at("/responses/422/content/application~1problem+json/examples").size())
                .isGreaterThanOrEqualTo(4);

        JsonNode components = doc.at("/components/schemas");
        assertThat(textFields(components)).contains("TransferRequest", "TransferResponse", "ErrorResponse",
                "FieldValidationError");
        JsonNode requestSchema = components.get("TransferRequest");
        assertThat(textFields(requestSchema.get("properties")))
                .contains("senderAccountNumber", "recipientAccountNumber", "amount", "currency", "description");
        assertThat(requestSchema.get("required").toString())
                .contains("senderAccountNumber", "recipientAccountNumber", "amount", "currency")
                .doesNotContain("description");
        JsonNode errorSchema = components.get("ErrorResponse");
        assertThat(textFields(errorSchema.get("properties")))
                .contains("type", "title", "status", "code", "detail", "traceId", "timestamp", "errors");
    }

    @Test
    void swaggerUiIsServed() {
        ResponseEntity<String> response = rest.getForEntity("/swagger-ui/index.html", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).contains("Swagger UI");
    }

    private static Set<String> textFields(JsonNode node) {
        Set<String> names = new java.util.LinkedHashSet<>();
        node.fieldNames().forEachRemaining(names::add);
        return names;
    }
}
