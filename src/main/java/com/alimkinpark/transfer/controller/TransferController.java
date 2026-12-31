package com.alimkinpark.transfer.controller;

import com.alimkinpark.transfer.dto.ErrorResponse;
import com.alimkinpark.transfer.dto.TransferRequest;
import com.alimkinpark.transfer.dto.TransferResponse;
import com.alimkinpark.transfer.filter.ApiKeyAuthFilter;
import com.alimkinpark.transfer.filter.RateLimitFilter;
import com.alimkinpark.transfer.service.TransferResult;
import com.alimkinpark.transfer.service.TransferService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.enums.ParameterIn;
import io.swagger.v3.oas.annotations.headers.Header;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.ExampleObject;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/transfers")
@Tag(name = "Transfers", description = "Inter-customer fund transfers")
public class TransferController {

    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private static final String PROBLEM_JSON = MediaType.APPLICATION_PROBLEM_JSON_VALUE;

    private final TransferService transferService;

    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    @Operation(
            operationId = "createTransfer",
            summary = "Transfer funds between two customer accounts",
            description = """
                    Atomically debits the sender and credits the recipient inside one PostgreSQL function call.
                    Accounts are row-locked in ascending id order to avoid deadlocks; concurrent requests with the
                    same idempotency key are serialized by an advisory lock.

                    Rate limit: default 10 requests per minute per API key. Responses carry `X-RateLimit-Limit`
                    and `X-RateLimit-Remaining`; rejections carry `Retry-After`.
                    """)
    @ApiResponses({
            @ApiResponse(responseCode = "201", description = "Transfer created and booked.",
                    headers = {
                            @Header(name = "X-Trace-Id", description = "Server-generated trace id for correlating logs.",
                                    schema = @Schema(type = "string")),
                            @Header(name = RateLimitFilter.LIMIT_HEADER, description = "Bucket capacity for the API key.",
                                    schema = @Schema(type = "integer")),
                            @Header(name = RateLimitFilter.REMAINING_HEADER, description = "Tokens left in the bucket after this request.",
                                    schema = @Schema(type = "integer"))
                    },
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = TransferResponse.class))),
            @ApiResponse(responseCode = "200",
                    description = "Replay of an already completed transfer with the same idempotency key and payload.",
                    headers = {
                            @Header(name = REPLAYED_HEADER, description = "Always `true` for a replay.",
                                    schema = @Schema(type = "string", allowableValues = "true")),
                            @Header(name = "X-Trace-Id", description = "Server-generated trace id for correlating logs.",
                                    schema = @Schema(type = "string"))
                    },
                    content = @Content(mediaType = MediaType.APPLICATION_JSON_VALUE,
                            schema = @Schema(implementation = TransferResponse.class))),
            @ApiResponse(responseCode = "400", description = "Validation failed, malformed body, or missing/invalid header.",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class),
                            examples = @ExampleObject(name = "validationFailed", value = """
                                    {
                                      "type": "urn:problem:fund-transfer:validation-failed",
                                      "title": "Bad Request",
                                      "status": 400,
                                      "code": "VALIDATION_FAILED",
                                      "detail": "Request validation failed",
                                      "traceId": "9b2f7f0e-4b1a-4a5e-9d5d-0d5f0b7c9a11",
                                      "timestamp": "2026-12-30T07:33:43.697Z",
                                      "errors": [{"field": "amount", "message": "must be at least 0.01"}]
                                    }
                                    """))),
            @ApiResponse(responseCode = "401", description = "Missing or invalid API key.",
                    headers = @Header(name = HttpHeaders.WWW_AUTHENTICATE, description = "API key challenge.",
                            schema = @Schema(type = "string")),
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "404", description = "Sender or recipient account does not exist.",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class),
                            examples = @ExampleObject(name = "accountNotFound", value = """
                                    {
                                      "type": "urn:problem:fund-transfer:account-not-found",
                                      "title": "Not Found",
                                      "status": 404,
                                      "code": "ACCOUNT_NOT_FOUND",
                                      "detail": "Sender account not found",
                                      "traceId": "1c1f0f7e-1f0e-4a5e-8f3e-6d6f2b8a9c22",
                                      "timestamp": "2026-12-30T07:33:43.709Z"
                                    }
                                    """))),
            @ApiResponse(responseCode = "409", description = "Idempotency key reused with a different payload, or concurrent modification conflict.",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class),
                            examples = @ExampleObject(name = "idempotencyKeyReused", value = """
                                    {
                                      "type": "urn:problem:fund-transfer:idempotency-key-reused",
                                      "title": "Conflict",
                                      "status": 409,
                                      "code": "IDEMPOTENCY_KEY_REUSED",
                                      "detail": "Idempotency-Key was already used with a different request payload",
                                      "traceId": "5e1a2b3c-4d5e-4f60-8a7b-9c0d1e2f3a44",
                                      "timestamp": "2026-12-30T07:33:43.676Z"
                                    }
                                    """))),
            @ApiResponse(responseCode = "415", description = "Content-Type is not application/json.",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "422", description = "Business rule violation.",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class),
                            examples = {
                                    @ExampleObject(name = "insufficientFunds", value = """
                                            {
                                              "type": "urn:problem:fund-transfer:insufficient-funds",
                                              "title": "Unprocessable Entity",
                                              "status": 422,
                                              "code": "INSUFFICIENT_FUNDS",
                                              "detail": "Insufficient balance in sender account",
                                              "traceId": "fe50c8f4-3f5e-4799-9ff1-55005d258a30",
                                              "timestamp": "2026-12-30T07:33:43.687Z"
                                            }
                                            """),
                                    @ExampleObject(name = "sameAccount", value = """
                                            {
                                              "type": "urn:problem:fund-transfer:same-account",
                                              "title": "Unprocessable Entity",
                                              "status": 422,
                                              "code": "SAME_ACCOUNT",
                                              "detail": "Sender and recipient accounts must be different"
                                            }
                                            """),
                                    @ExampleObject(name = "accountNotActive", value = """
                                            {
                                              "type": "urn:problem:fund-transfer:account-not-active",
                                              "title": "Unprocessable Entity",
                                              "status": 422,
                                              "code": "ACCOUNT_NOT_ACTIVE",
                                              "detail": "Sender account is not active"
                                            }
                                            """),
                                    @ExampleObject(name = "currencyNotSupported", value = """
                                            {
                                              "type": "urn:problem:fund-transfer:currency-not-supported",
                                              "title": "Unprocessable Entity",
                                              "status": 422,
                                              "code": "CURRENCY_NOT_SUPPORTED",
                                              "detail": "Unsupported currency: USD"
                                            }
                                            """)
                            })),
            @ApiResponse(responseCode = "429", description = "Rate limit exceeded for this API key.",
                    headers = {
                            @Header(name = HttpHeaders.RETRY_AFTER, description = "Seconds to wait before retrying.",
                                    schema = @Schema(type = "integer")),
                            @Header(name = RateLimitFilter.LIMIT_HEADER, schema = @Schema(type = "integer")),
                            @Header(name = RateLimitFilter.REMAINING_HEADER, schema = @Schema(type = "integer"))
                    },
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class))),
            @ApiResponse(responseCode = "500", description = "Unexpected server error.",
                    content = @Content(mediaType = PROBLEM_JSON, schema = @Schema(implementation = ErrorResponse.class)))
    })
    public ResponseEntity<TransferResponse> transfer(
            @Parameter(hidden = true)
            @RequestAttribute(ApiKeyAuthFilter.ATTRIBUTE) String apiKeyId,
            @Parameter(name = IDEMPOTENCY_HEADER, in = ParameterIn.HEADER, required = true,
                    description = "Client-generated unique key for this transfer attempt. Scoped per API key. Retries of the same transfer must reuse the key and payload.",
                    schema = @Schema(type = "string", pattern = "^[A-Za-z0-9_-]{8,64}$", minLength = 8, maxLength = 64),
                    example = "transfer-key-00000001")
            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        TransferResult result = transferService.transfer(apiKeyId, idempotencyKey, request);
        ResponseEntity.BodyBuilder builder = ResponseEntity
                .status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED);
        if (result.replayed()) {
            builder.header(REPLAYED_HEADER, "true");
        }
        return builder.body(result.response());
    }
}
