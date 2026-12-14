package org.example.accounts;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/** The log of TRANSFER calls, stored in the {@code transfers} table. */
public class TransactionRepository {

    private static final int MAX_MESSAGE = 1000;

    private final Database db;

    public TransactionRepository(Database db) {
        this.db = db;
    }

    /** Stores one TRANSFER call and its result, on the caller's connection and transaction. */
    public void record(Connection c, TransferRequest request, Transaction.Result result,
                       int httpStatus, String message) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(
                "INSERT INTO transfers (from_account_id, to_account_id, amount, result, http_status, message, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setObject(1, request == null ? null : request.fromAccountId(), Types.BIGINT);
            ps.setObject(2, request == null ? null : request.toAccountId(), Types.BIGINT);
            ps.setObject(3, request == null ? null : request.amount(), Types.DOUBLE);
            ps.setString(4, result.name());
            ps.setInt(5, httpStatus);
            ps.setString(6, message == null || message.length() <= MAX_MESSAGE
                    ? message : message.substring(0, MAX_MESSAGE));
            ps.setObject(7, AccountRepository.now());
            ps.executeUpdate();
        }
    }

    /** All logged TRANSFER calls, oldest first. */
    public List<Transaction> findAll() {
        try (Connection c = db.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "SELECT id, from_account_id, to_account_id, amount, result, http_status, message, created_at "
                             + "FROM transfers ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            List<Transaction> result = new ArrayList<>();
            while (rs.next()) {
                result.add(new Transaction(
                        rs.getLong("id"),
                        rs.getObject("from_account_id", Long.class),
                        rs.getObject("to_account_id", Long.class),
                        rs.getObject("amount", Double.class),
                        Transaction.Result.valueOf(rs.getString("result")),
                        rs.getInt("http_status"),
                        rs.getString("message"),
                        rs.getObject("created_at", OffsetDateTime.class).toInstant()));
            }
            return result;
        } catch (SQLException e) {
            throw new DatabaseException("Could not list transactions", e);
        }
    }
}
