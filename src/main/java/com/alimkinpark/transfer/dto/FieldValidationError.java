package com.alimkinpark.transfer.dto;

import com.alimkinpark.transfer.dto.FieldValidationError;

public record FieldValidationError(String field, String message) {
}
