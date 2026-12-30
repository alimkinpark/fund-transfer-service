package com.alimkinpark.transfer.repository;

import com.alimkinpark.transfer.dto.TransferRequest;
import com.alimkinpark.transfer.entity.Transfer;
import com.alimkinpark.transfer.exception.ApiException;
import com.alimkinpark.transfer.exception.SqlErrorTranslator;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Invokes the {@code fn_transfer_funds} database function. All locking, balance mutation and
 * idempotency bookkeeping happens inside that single statement, so the call is atomic even without
 * a surrounding Spring transaction.
 */
@Repository
public class TransferRepository {

    public record StoredTransfer(Transfer transfer, boolean replayed) {
    }

    private static final String CALL_SQL =
            "SELECT outcome, transfer_id, reference_number, sender_account_number, "
                    + "recipient_account_number, amount, currency, description, status, created_at "
                    + "FROM fn_transfer_funds(?, ?, ?, ?, ?, ?, ?, ?)";

    private final JdbcTemplate jdbcTemplate;
    private final SqlErrorTranslator errorTranslator;

    public TransferRepository(JdbcTemplate jdbcTemplate, SqlErrorTranslator errorTranslator) {
        this.jdbcTemplate = jdbcTemplate;
        this.errorTranslator = errorTranslator;
    }

    public StoredTransfer execute(String apiKeyId, String idempotencyKey, String requestHash,
                                  TransferRequest request) {
        try {
            return query(apiKeyId, idempotencyKey, requestHash, request);
        } catch (DataAccessException ex) {
            ApiException apiException = errorTranslator.translate(ex);
            if (apiException != null) {
                throw apiException;
            }
            throw ex;
        }
    }

    private StoredTransfer query(String apiKeyId, String idempotencyKey, String requestHash,
                                 TransferRequest request) {
        String description = request.normalizedDescription();
        List<StoredTransfer> rows = jdbcTemplate.query(connection -> {
            PreparedStatement ps = connection.prepareStatement(CALL_SQL);
            ps.setString(1, apiKeyId);
            ps.setString(2, idempotencyKey);
            ps.setString(3, requestHash);
            ps.setString(4, request.senderAccountNumber());
            ps.setString(5, request.recipientAccountNumber());
            ps.setBigDecimal(6, request.amount());
            ps.setString(7, request.currency());
            if (description == null) {
                ps.setNull(8, Types.VARCHAR);
            } else {
                ps.setString(8, description);
            }
            return ps;
        }, (ResultSet rs, int rowNum) -> new StoredTransfer(
                new Transfer(
                        rs.getLong("transfer_id"),
                        rs.getString("reference_number"),
                        rs.getString("sender_account_number"),
                        rs.getString("recipient_account_number"),
                        rs.getBigDecimal("amount").setScale(2),
                        rs.getString("currency"),
                        rs.getString("description"),
                        rs.getString("status"),
                        rs.getObject("created_at", OffsetDateTime.class)),
                "REPLAYED".equals(rs.getString("outcome"))));
        if (rows.size() != 1) {
            throw new IllegalStateException("fn_transfer_funds returned " + rows.size() + " rows");
        }
        return rows.get(0);
    }
}
