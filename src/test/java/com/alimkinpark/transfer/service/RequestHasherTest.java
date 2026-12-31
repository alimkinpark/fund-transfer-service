package com.alimkinpark.transfer.service;

import com.alimkinpark.transfer.dto.TransferRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import static org.assertj.core.api.Assertions.assertThat;

class RequestHasherTest {

    private static TransferRequest request(String amount, String description) {
        return new TransferRequest("1000000001", "1000000002", new BigDecimal(amount), "IDR", description);
    }

    @Test
    void samePayloadProducesSameHash() {
        assertThat(RequestHasher.hash(request("150000.00", "Bayar kontrakan")))
                .isEqualTo(RequestHasher.hash(request("150000.00", "Bayar kontrakan")));
    }

    @Test
    void amountScaleIsNormalized() {
        assertThat(RequestHasher.hash(request("150000", "Bayar kontrakan")))
                .isEqualTo(RequestHasher.hash(request("150000.0", "Bayar kontrakan")))
                .isEqualTo(RequestHasher.hash(request("150000.00", "Bayar kontrakan")));
    }

    @Test
    void descriptionWhitespaceAndNullAreNormalized() {
        assertThat(RequestHasher.hash(request("100.00", null)))
                .isEqualTo(RequestHasher.hash(request("100.00", "   ")))
                .isEqualTo(RequestHasher.hash(request("100.00", "")));
        assertThat(RequestHasher.hash(request("100.00", "  sewa  ")))
                .isEqualTo(RequestHasher.hash(request("100.00", "sewa")));
    }

    @Test
    void differentPayloadProducesDifferentHash() {
        String base = RequestHasher.hash(request("150000.00", "Bayar kontrakan"));
        assertThat(RequestHasher.hash(request("150001.00", "Bayar kontrakan"))).isNotEqualTo(base);
        assertThat(RequestHasher.hash(request("150000.00", "Bayar listrik"))).isNotEqualTo(base);
    }

    @Test
    void hashIsLowercaseHexSha256() {
        assertThat(RequestHasher.hash(request("1.00", null))).matches("[0-9a-f]{64}");
    }
}
