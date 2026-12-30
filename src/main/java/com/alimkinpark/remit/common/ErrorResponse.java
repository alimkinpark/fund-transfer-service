package com.alimkinpark.remit.common;

import com.fasterxml.jackson.annotation.JsonInclude;

import java.time.Instant;
import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ErrorResponse(
        String type,
        String title,
        int status,
        String code,
        String detail,
        String traceId,
        Instant timestamp,
        List<FieldValidationError> errors
) {
}
