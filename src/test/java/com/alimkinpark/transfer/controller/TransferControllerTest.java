package com.alimkinpark.transfer.controller;

import com.alimkinpark.transfer.service.TransferResult;
import com.alimkinpark.transfer.service.TransferService;

import com.alimkinpark.transfer.dto.TransferResponse;
import com.alimkinpark.transfer.exception.ApiErrorCode;
import com.alimkinpark.transfer.exception.ApiException;
import com.alimkinpark.transfer.exception.GlobalExceptionHandler;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.converter.json.MappingJackson2HttpMessageConverter;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import static org.hamcrest.Matchers.containsString;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ExtendWith(MockitoExtension.class)
class TransferControllerTest {

    private static final String BODY = """
            {
              "senderAccountNumber": "1000000001",
              "recipientAccountNumber": "1000000002",
              "amount": 150000.00,
              "currency": "IDR",
              "description": "Bayar kontrakan"
            }
            """;

    @Mock
    private TransferService transferService;

    private MockMvc mockMvc;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = JsonMapper.builder()
                .addModule(new JavaTimeModule())
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true)
                .build();
        mockMvc = MockMvcBuilders.standaloneSetup(new TransferController(transferService))
                .setControllerAdvice(new GlobalExceptionHandler())
                .setMessageConverters(new MappingJackson2HttpMessageConverter(mapper))
                .build();
    }

    private static TransferResponse response() {
        return new TransferResponse(1L, "TRF-20261230-abcdef123456", "1000000001", "1000000002",
                new BigDecimal("150000.00"), "IDR", "Bayar kontrakan", "COMPLETED",
                OffsetDateTime.parse("2026-12-30T10:00:00+07:00"));
    }

    @Test
    void newTransferReturns201() throws Exception {
        when(transferService.transfer(anyString(), anyString(), any()))
                .thenReturn(new TransferResult(response(), false));

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isCreated())
                .andExpect(header().doesNotExist("Idempotent-Replayed"))
                .andExpect(jsonPath("$.transferId").value(1))
                .andExpect(jsonPath("$.amount").value(150000.00))
                .andExpect(jsonPath("$.status").value("COMPLETED"));
    }

    @Test
    void replayedTransferReturns200WithHeader() throws Exception {
        when(transferService.transfer(anyString(), anyString(), any()))
                .thenReturn(new TransferResult(response(), true));

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isOk())
                .andExpect(header().string("Idempotent-Replayed", "true"))
                .andExpect(jsonPath("$.transferId").value(1));
    }

    @Test
    void missingIdempotencyKeyReturns400() throws Exception {
        mockMvc.perform(post("/api/v1/transfers")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isBadRequest())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.detail", containsString("Idempotency-Key")));
    }

    @Test
    void invalidFieldsReturn400WithFieldErrors() throws Exception {
        String invalid = """
                {
                  "senderAccountNumber": "123",
                  "recipientAccountNumber": "",
                  "amount": -5,
                  "currency": "rp",
                  "description": "x"
                }
                """;

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(invalid))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.errors[?(@.field=='senderAccountNumber')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field=='recipientAccountNumber')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field=='amount')]").exists())
                .andExpect(jsonPath("$.errors[?(@.field=='currency')]").exists());
    }

    @Test
    void malformedJsonReturns400() throws Exception {
        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{not json"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void unknownFieldIsRejected() throws Exception {
        String extra = BODY.replace("\"description\"", "\"unexpected\": 1, \"description\"");

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(extra))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.code").value("MALFORMED_REQUEST"));
    }

    @Test
    void domainExceptionIsMappedToProblemDetail() throws Exception {
        when(transferService.transfer(anyString(), anyString(), any()))
                .thenThrow(new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.INSUFFICIENT_FUNDS,
                        "Insufficient balance in sender account"));

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isUnprocessableEntity())
                .andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(jsonPath("$.type").value("urn:problem:fund-transfer:insufficient-funds"))
                .andExpect(jsonPath("$.code").value("INSUFFICIENT_FUNDS"))
                .andExpect(jsonPath("$.status").value(422))
                .andExpect(jsonPath("$.detail").value("Insufficient balance in sender account"));
    }

    @Test
    void wrongHttpMethodReturns405() throws Exception {
        mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get("/api/v1/transfers")
                        .requestAttr("apiKeyId", "key-0"))
                .andExpect(status().isMethodNotAllowed())
                .andExpect(jsonPath("$.code").value("METHOD_NOT_ALLOWED"));
    }

    @Test
    void unexpectedExceptionReturns500WithoutLeakingMessage() throws Exception {
        when(transferService.transfer(anyString(), anyString(), any()))
                .thenThrow(new RuntimeException("db password is secret"));

        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(BODY))
                .andExpect(status().isInternalServerError())
                .andExpect(jsonPath("$.code").value("INTERNAL_ERROR"))
                .andExpect(jsonPath("$.detail").value("An unexpected error occurred"));
    }

    @Test
    void unsupportedContentTypeReturns415() throws Exception {
        mockMvc.perform(post("/api/v1/transfers")
                        .header("Idempotency-Key", "transfer-key-0001")
                        .requestAttr("apiKeyId", "key-0")
                        .contentType(MediaType.TEXT_PLAIN)
                        .content("hello"))
                .andExpect(status().isUnsupportedMediaType())
                .andExpect(jsonPath("$.code").value("UNSUPPORTED_MEDIA_TYPE"));
    }
}
