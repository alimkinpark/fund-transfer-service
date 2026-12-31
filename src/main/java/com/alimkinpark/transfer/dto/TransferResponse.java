package com.alimkinpark.transfer.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import io.swagger.v3.oas.annotations.media.Schema;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@JsonInclude(JsonInclude.Include.NON_NULL)
@Schema(description = "Booked transfer")
public record TransferResponse(
        @Schema(description = "Transfer identifier", example = "1")
        long transferId,

        @Schema(description = "Human-readable transfer reference", example = "TRF-20261230-9D3EC37F64D0")
        String referenceNumber,

        @Schema(example = "1000000001")
        String senderAccountNumber,

        @Schema(example = "1000000002")
        String recipientAccountNumber,

        @Schema(example = "150000.00")
        BigDecimal amount,

        @Schema(example = "IDR")
        String currency,

        @Schema(example = "Bayar kontrakan")
        String description,

        @Schema(example = "COMPLETED")
        String status,

        @Schema(description = "Time the transfer was booked", example = "2026-12-30T07:33:43.612848Z")
        OffsetDateTime createdAt
) {
}
