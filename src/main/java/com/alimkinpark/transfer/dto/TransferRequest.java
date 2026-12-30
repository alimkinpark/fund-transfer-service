package com.alimkinpark.transfer.dto;

import com.alimkinpark.transfer.dto.TransferRequest;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.math.BigDecimal;

public record TransferRequest(
        @NotBlank(message = "must not be blank")
        @Pattern(regexp = "\\d{10}", message = "must be exactly 10 digits")
        String senderAccountNumber,

        @NotBlank(message = "must not be blank")
        @Pattern(regexp = "\\d{10}", message = "must be exactly 10 digits")
        String recipientAccountNumber,

        @NotNull(message = "must not be null")
        @DecimalMin(value = "0.01", message = "must be at least 0.01")
        @Digits(integer = 17, fraction = 2, message = "must have at most 17 integer digits and 2 decimal places")
        BigDecimal amount,

        @NotBlank(message = "must not be blank")
        @Pattern(regexp = "[A-Z]{3}", message = "must be a 3-letter uppercase ISO currency code")
        String currency,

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
