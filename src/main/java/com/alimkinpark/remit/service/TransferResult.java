package com.alimkinpark.remit.service;

import com.alimkinpark.remit.dto.TransferResponse;

public record TransferResult(TransferResponse response, boolean replayed) {
}
