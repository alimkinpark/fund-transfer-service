package com.alimkinpark.transfer.exception;

import com.alimkinpark.transfer.exception.ApiErrorCode;
import com.alimkinpark.transfer.exception.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.UncategorizedSQLException;
import java.sql.SQLException;

import static org.assertj.core.api.Assertions.assertThat;

class SqlErrorTranslatorTest {

    private final SqlErrorTranslator translator = new SqlErrorTranslator();

    private ApiException translate(String sqlState, String message) {
        SQLException sqlException = new SQLException(message, sqlState);
        return translator.translate(new UncategorizedSQLException("call", "SELECT fn_transfer_funds()", sqlException));
    }

    @Test
    void mapsNotFound() {
        ApiException ex = translate("RM404", "ACCOUNT_NOT_FOUND:Sender account not found");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.ACCOUNT_NOT_FOUND);
        assertThat(ex.getDetail()).isEqualTo("Sender account not found");
    }

    @Test
    void mapsIdempotencyConflict() {
        ApiException ex = translate("RM409", "IDEMPOTENCY_KEY_REUSED:key reused");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.IDEMPOTENCY_KEY_REUSED);
        assertThat(ex.getDetail()).isEqualTo("key reused");
    }

    @Test
    void mapsBusinessRuleViolation() {
        ApiException ex = translate("RM422", "INSUFFICIENT_FUNDS:Insufficient balance in sender account");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.UNPROCESSABLE_ENTITY);
        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.INSUFFICIENT_FUNDS);
    }

    @Test
    void mapsSerializationFailureWhenNoCodePresent() {
        ApiException ex = translate("40001", "could not serialize access");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.CONCURRENT_MODIFICATION);
    }

    @Test
    void mapsDeadlockWhenNoCodePresent() {
        ApiException ex = translate("40P01", "deadlock detected");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.CONCURRENT_MODIFICATION);
    }

    @Test
    void mapsUniqueViolationToIdempotencyConflict() {
        ApiException ex = translate("23505", "duplicate key value violates unique constraint");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.CONFLICT);
        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.IDEMPOTENCY_KEY_REUSED);
    }

    @Test
    void parsesDriverPrefixedMultilineMessage() {
        ApiException ex = translate("RM404",
                "ERROR: ACCOUNT_NOT_FOUND:Sender account not found\n  Where: PL/pgSQL function fn_transfer_funds line 53 at RAISE");
        assertThat(ex.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(ex.getCode()).isEqualTo(ApiErrorCode.ACCOUNT_NOT_FOUND);
        assertThat(ex.getDetail()).isEqualTo("Sender account not found");
    }

    @Test
    void unknownStateReturnsNull() {
        assertThat(translate("XX000", "internal error")).isNull();
    }

    @Test
    void nonSqlExceptionReturnsNull() {
        assertThat(translator.translate(new DataIntegrityViolationException("no sql cause"))).isNull();
    }
}
