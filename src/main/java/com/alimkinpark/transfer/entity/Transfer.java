package com.alimkinpark.transfer.entity;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

/**
 * Row of the {@code transfers} table as returned by {@code fn_transfer_funds}.
 */
public record Transfer(
        Long id,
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
