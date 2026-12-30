package com.alimkinpark.transfer.service;

import com.alimkinpark.transfer.service.RequestHasher;
import com.alimkinpark.transfer.dto.TransferRequest;

import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

/**
 * Produces a stable SHA-256 fingerprint of a normalized transfer request. Used to detect reuse of
 * an idempotency key with a different payload. Normalization means 150000, 150000.0 and 150000.00
 * are the same amount, and surrounding whitespace in text fields is ignored.
 */
public final class RequestHasher {

    private RequestHasher() {
    }

    public static String hash(TransferRequest request) {
        String description = request.normalizedDescription();
        String canonical = String.join("\u001f",
                request.senderAccountNumber().trim(),
                request.recipientAccountNumber().trim(),
                request.amount().setScale(2, RoundingMode.UNNECESSARY).toPlainString(),
                request.currency().trim(),
                description == null ? "" : description);
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
