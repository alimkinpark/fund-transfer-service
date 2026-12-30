package com.alimkinpark.transfer.service;

import com.alimkinpark.transfer.dto.TransferRequest;
import com.alimkinpark.transfer.dto.TransferResponse;
import com.alimkinpark.transfer.entity.Transfer;
import com.alimkinpark.transfer.exception.ApiErrorCode;
import com.alimkinpark.transfer.exception.ApiException;
import com.alimkinpark.transfer.repository.TransferRepository;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import java.util.List;
import java.util.regex.Pattern;

@Service
public class TransferService {

    public static final String IDEMPOTENCY_KEY_PATTERN_TEXT = "^[A-Za-z0-9_-]{8,64}$";
    private static final Pattern IDEMPOTENCY_KEY_PATTERN = Pattern.compile(IDEMPOTENCY_KEY_PATTERN_TEXT);
    private static final List<String> SUPPORTED_CURRENCIES = List.of("IDR");

    private final TransferRepository repository;

    public TransferService(TransferRepository repository) {
        this.repository = repository;
    }

    public TransferResult transfer(String apiKeyId, String idempotencyKey, TransferRequest request) {
        validateIdempotencyKey(idempotencyKey);
        if (!SUPPORTED_CURRENCIES.contains(request.currency())) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, ApiErrorCode.CURRENCY_NOT_SUPPORTED,
                    "Unsupported currency: " + request.currency());
        }
        String requestHash = RequestHasher.hash(request);
        TransferRepository.StoredTransfer stored = repository.execute(
                apiKeyId, idempotencyKey, requestHash, request);
        return new TransferResult(toResponse(stored.transfer()), stored.replayed());
    }

    private static TransferResponse toResponse(Transfer transfer) {
        return new TransferResponse(
                transfer.id(),
                transfer.referenceNumber(),
                transfer.senderAccountNumber(),
                transfer.recipientAccountNumber(),
                transfer.amount(),
                transfer.currency(),
                transfer.description(),
                transfer.status(),
                transfer.createdAt());
    }

    private void validateIdempotencyKey(String idempotencyKey) {
        if (idempotencyKey == null || !IDEMPOTENCY_KEY_PATTERN.matcher(idempotencyKey).matches()) {
            throw new ApiException(HttpStatus.BAD_REQUEST, ApiErrorCode.VALIDATION_FAILED,
                    "Idempotency-Key header must match " + IDEMPOTENCY_KEY_PATTERN_TEXT);
        }
    }
}
