package com.alimkinpark.remit.transfer;

import com.alimkinpark.remit.common.ApiErrorCode;
import com.alimkinpark.remit.common.ApiException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;

import java.math.BigDecimal;
import java.time.OffsetDateTime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TransferServiceTest {

    private static final String KEY = "transfer-key-0001";
    private static final String API_KEY_ID = "key-0";

    @Mock
    private TransferRepository repository;

    private TransferService service;

    @BeforeEach
    void setUp() {
        service = new TransferService(repository);
    }

    private static TransferRequest validRequest() {
        return new TransferRequest("1000000001", "1000000002", new BigDecimal("150000.00"), "IDR", "Bayar sewa");
    }

    @Test
    void newTransferIsCreatedAndHashMatchesRequest() {
        TransferResponse response = new TransferResponse(1L, "TRF-1", "1000000001", "1000000002",
                new BigDecimal("150000.00"), "IDR", "Bayar sewa", "COMPLETED", OffsetDateTime.now());
        when(repository.execute(eq(API_KEY_ID), eq(KEY), any(), any()))
                .thenReturn(new TransferRepository.StoredTransfer(response, false));

        TransferResult result = service.transfer(API_KEY_ID, KEY, validRequest());

        assertThat(result.replayed()).isFalse();
        assertThat(result.response()).isEqualTo(response);
        ArgumentCaptor<String> hash = ArgumentCaptor.forClass(String.class);
        verify(repository).execute(eq(API_KEY_ID), eq(KEY), hash.capture(), any());
        assertThat(hash.getValue()).isEqualTo(RequestHasher.hash(validRequest()));
    }

    @Test
    void replayedTransferIsFlagged() {
        TransferResponse response = new TransferResponse(1L, "TRF-1", "1000000001", "1000000002",
                new BigDecimal("150000.00"), "IDR", "Bayar sewa", "COMPLETED", OffsetDateTime.now());
        when(repository.execute(eq(API_KEY_ID), eq(KEY), any(), any()))
                .thenReturn(new TransferRepository.StoredTransfer(response, true));

        TransferResult result = service.transfer(API_KEY_ID, KEY, validRequest());

        assertThat(result.replayed()).isTrue();
        assertThat(result.response()).isEqualTo(response);
    }

    @ParameterizedTest
    @ValueSource(strings = {"short", "has space in it", "bad/char!", "abcdefghijklmnopqrstuvwxyz0123456789abcdefghijklmnopqrstuvwxyz012"})
    void invalidIdempotencyKeyIsRejected(String key) {
        assertThatThrownBy(() -> service.transfer(API_KEY_ID, key, validRequest()))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.BAD_REQUEST);
                    assertThat(ex.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED);
                });
        verifyNoInteractions(repository);
    }

    @Test
    void nullIdempotencyKeyIsRejected() {
        assertThatThrownBy(() -> service.transfer(API_KEY_ID, null, validRequest()))
                .isInstanceOfSatisfying(ApiException.class, ex ->
                        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.VALIDATION_FAILED));
    }

    @Test
    void unsupportedCurrencyIsRejectedBeforeDatabaseCall() {
        TransferRequest request = new TransferRequest("1000000001", "1000000002",
                new BigDecimal("10.00"), "USD", null);

        assertThatThrownBy(() -> service.transfer(API_KEY_ID, KEY, request))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
                    assertThat(ex.getCode()).isEqualTo(ApiErrorCode.CURRENCY_NOT_SUPPORTED);
                });
        verifyNoInteractions(repository);
    }
}
