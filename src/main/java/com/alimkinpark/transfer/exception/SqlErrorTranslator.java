package com.alimkinpark.transfer.exception;

import com.alimkinpark.transfer.exception.SqlErrorTranslator;
import com.alimkinpark.transfer.exception.ApiErrorCode;
import com.alimkinpark.transfer.exception.ApiException;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import java.sql.SQLException;
import java.util.Locale;

/**
 * Maps PostgreSQL error codes raised by {@code fn_transfer_funds} to API errors.
 *
 * <p>Custom SQLSTATEs: {@code RM404} (not found), {@code RM409} (idempotency conflict),
 * {@code RM422} (business rule violation). The error message carries {@code CODE:detail}.
 */
@Component
public class SqlErrorTranslator {

    public static final String SQLSTATE_NOT_FOUND = "RM404";
    public static final String SQLSTATE_CONFLICT = "RM409";
    public static final String SQLSTATE_UNPROCESSABLE = "RM422";

    public ApiException translate(DataAccessException ex) {
        SQLException sql = findSqlException(ex);
        if (sql == null || sql.getSQLState() == null) {
            return null;
        }
        String state = sql.getSQLState();
        String codeName = "";
        String detail = "";
        // PostgreSQL PSQLException messages look like "ERROR: CODE:detail\n  Where: ...".
        // The first line is the message we raised; strip the driver prefix before parsing.
        String message = sql.getMessage() == null ? "" : sql.getMessage();
        String firstLine = message.split("\\R", 2)[0].trim();
        if (firstLine.startsWith("ERROR:")) {
            firstLine = firstLine.substring("ERROR:".length()).trim();
        }
        int colon = firstLine.indexOf(':');
        if (colon > 0) {
            codeName = firstLine.substring(0, colon).trim();
        }
        detail = colon >= 0 ? firstLine.substring(colon + 1).trim() : firstLine;

        HttpStatus status;
        switch (state) {
            case SQLSTATE_NOT_FOUND -> status = HttpStatus.NOT_FOUND;
            case SQLSTATE_CONFLICT -> status = HttpStatus.CONFLICT;
            case SQLSTATE_UNPROCESSABLE -> status = HttpStatus.UNPROCESSABLE_ENTITY;
            case "40001", "40P01" -> status = HttpStatus.CONFLICT;
            case "23505" -> status = HttpStatus.CONFLICT;
            default -> {
                return null;
            }
        }
        ApiErrorCode code;
        try {
            code = ApiErrorCode.valueOf(codeName.toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            if ("40001".equals(state) || "40P01".equals(state)) {
                code = ApiErrorCode.CONCURRENT_MODIFICATION;
            } else if ("23505".equals(state)) {
                code = ApiErrorCode.IDEMPOTENCY_KEY_REUSED;
            } else {
                return null;
            }
        }
        return new ApiException(status, code, detail.isBlank() ? code.name() : detail);
    }

    private SQLException findSqlException(Throwable throwable) {
        Throwable current = throwable;
        while (current != null) {
            if (current instanceof SQLException sqlException) {
                return sqlException;
            }
            current = current.getCause();
        }
        return null;
    }
}
