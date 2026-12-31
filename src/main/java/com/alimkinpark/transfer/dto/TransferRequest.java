package com.alimkinpark.transfer.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

@Schema(description = "Fund transfer request")
public record TransferRequest(
        @Schema(description = "Sender account number, exactly 10 digits", example = "1000000001",
                requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^\\d{10}$")
        @NotBlank(message = "must not be blank")
        @Pattern(regexp = "\\d{10}", message = "must be exactly 10 digits")
        String senderAccountNumber,

        @Schema(description = "Recipient account number, exactly 10 digits", example = "1000000002",
                requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^\\d{10}$")
        @NotBlank(message = "must not be blank")
        @Pattern(regexp = "\\d{10}", message = "must be exactly 10 digits")
        String recipientAccountNumber,

        @Schema(description = "Amount to transfer, at least 0.01 with at most 2 decimal places", example = "150000.00",
                requiredMode = Schema.RequiredMode.REQUIRED, minimum = "0.01", maximum = "99999999999999999.99")
        @NotNull(message = "must not be null")
        @DecimalMin(value = "0.01", message = "must be at least 0.01")
        @Digits(integer = 17, fraction = 2, message = "must have at most 17 integer digits and 2 decimal places")
        BigDecimal amount,

        @Schema(description = "ISO 4217 currency code. Currently only IDR is supported.", example = "IDR",
                requiredMode = Schema.RequiredMode.REQUIRED, pattern = "^[A-Z]{3}$")
        @NotBlank(message = "must not be blank")
        @Pattern(regexp = "[A-Z]{3}", message = "must be a 3-letter uppercase ISO currency code")
        String currency,

        @Schema(description = "Optional transfer note", example = "Bayar kontrakan", maxLength = 140,
                requiredMode = Schema.RequiredMode.NOT_REQUIRED)
        @Size(max = 140, message = "must be at most 140 characters")
        String description
) {

    /** Trimmed description, with blank treated as absent. */
    public String normalizedDescription() {
        if (description == null) {
            return null;
        }
        String trimmed = description.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
