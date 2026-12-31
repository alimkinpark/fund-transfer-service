package com.alimkinpark.transfer.dto;

import io.swagger.v3.oas.annotations.media.Schema;

@Schema(description = "Field-level validation failure")
public record FieldValidationError(
        @Schema(description = "Request field name", example = "amount")
        String field,

        @Schema(description = "Validation message", example = "must be at least 0.01")
        String message
) {
}
