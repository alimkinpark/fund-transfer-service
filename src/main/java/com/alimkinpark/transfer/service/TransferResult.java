package com.alimkinpark.transfer.service;

import com.alimkinpark.transfer.dto.TransferResponse;

public record TransferResult(TransferResponse response, boolean replayed) {
}
