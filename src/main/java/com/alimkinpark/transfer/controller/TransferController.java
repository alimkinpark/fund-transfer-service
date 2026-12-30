package com.alimkinpark.transfer.controller;

import com.alimkinpark.transfer.service.TransferResult;
import com.alimkinpark.transfer.service.TransferService;

import com.alimkinpark.transfer.dto.TransferResponse;
import com.alimkinpark.transfer.dto.TransferRequest;

import com.alimkinpark.transfer.filter.ApiKeyAuthFilter;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {

    public static final String IDEMPOTENCY_HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final TransferService transferService;

    public TransferController(TransferService transferService) {
        this.transferService = transferService;
    }

    @PostMapping
    public ResponseEntity<TransferResponse> transfer(
            @RequestAttribute(ApiKeyAuthFilter.ATTRIBUTE) String apiKeyId,
            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
            @Valid @RequestBody TransferRequest request) {
        TransferResult result = transferService.transfer(apiKeyId, idempotencyKey, request);
        ResponseEntity.BodyBuilder builder = ResponseEntity
                .status(result.replayed() ? HttpStatus.OK : HttpStatus.CREATED);
        if (result.replayed()) {
            builder.header(REPLAYED_HEADER, "true");
        }
        return builder.body(result.response());
    }
}
