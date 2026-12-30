package com.alimkinpark.transfer.dto;

import com.alimkinpark.transfer.dto.TransferResponse;
import com.fasterxml.jackson.annotation.JsonInclude;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record TransferResponse(
        long transferId,
        String referenceNumber,
        String senderAccountNumber,
        String recipientAccountNumber,
        BigDecimal amount,
        String currency,
        String description,
        String status,
        OffsetDateTime createdAt
) {
}
