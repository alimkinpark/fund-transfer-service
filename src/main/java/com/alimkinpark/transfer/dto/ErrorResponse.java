package com.alimkinpark.transfer.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "RFC 9457 Problem Details extended with a stable error code and trace id")
public record ErrorResponse(
        @Schema(description = "Problem type URI", example = "urn:problem:fund-transfer:insufficient-funds")
        String type,

        @Schema(example = "Unprocessable Entity")
        String title,

        @Schema(example = "422")
        int status,

        @Schema(description = "Stable machine-readable error code", example = "INSUFFICIENT_FUNDS")
        String code,

        @Schema(example = "Insufficient balance in sender account")
        String detail,

        @Schema(description = "Server-generated trace id, also returned in the X-Trace-Id header",
                example = "fe50c8f4-3f5e-4799-9ff1-55005d258a30")
        String traceId,

        @Schema(example = "2026-12-30T07:33:43.687018Z")
        Instant timestamp,

        @Schema(description = "Field errors, present for validation failures")
        List<FieldValidationError> errors
) {
}
