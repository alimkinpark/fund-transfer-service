package com.alimkinpark.remit.dto;

import com.alimkinpark.remit.dto.FieldValidationError;

public record FieldValidationError(String field, String message) {
}
