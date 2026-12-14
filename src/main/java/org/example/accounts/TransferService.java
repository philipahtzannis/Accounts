package org.example.accounts;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

/**
 * Runs TRANSFER calls. Every call is logged in the {@code transfers} table with its result,
 * whether it succeeds or fails. A successful transfer and its log row are committed in the same
 * database transaction, so a balance change is never stored without its log row.
 */
public class TransferService {

    private final Database db;
    private final AccountRepository accounts;
    private final TransactionRepository transactions;

    public TransferService(Database db, AccountRepository accounts, TransactionRepository transactions) {
        this.db = db;
        this.accounts = accounts;
        this.transactions = transactions;
    }

    /**
     * Validates and carries out a transfer.
     *
     * @return the source and destination accounts with their new balances
     * @throws TransferException with the HTTP status to answer with (400, 404 or 409)
     */
    public List<Account> transfer(TransferRequest request) {
        String invalid = validate(request);
        if (invalid != null) {
            logFailure(request, 400, invalid);
            throw new TransferException(400, invalid);
        }

        try (Connection c = db.getConnection()) {
            c.setAutoCommit(false);
            try {
                List<Account> result = accounts.transfer(c, request.fromAccountId(), request.toAccountId(),
                        BigDecimal.valueOf(request.amount()));
                transactions.record(c, request, Transaction.Result.SUCCESS, 200, null);
                c.commit();
                return result;
            } catch (TransferException e) {
                c.rollback();
                transactions.record(c, request, Transaction.Result.FAILED, e.status(), e.getMessage());
                c.commit();
                throw e;
            } catch (SQLException | RuntimeException e) {
                c.rollback();
                throw e;
            }
        } catch (TransferException e) {
            throw e;
        } catch (SQLException | RuntimeException e) {
            // Unexpected error: nothing was committed, so log the failure separately
            logFailure(request, 500, "Internal error: " + e.getMessage());
            throw e instanceof RuntimeException re ? re : new DatabaseException("Transfer failed", e);
        }
    }

    /** Logs a TRANSFER call whose body could not be read as JSON. */
    public void recordUnreadableRequest(String message) {
        logFailure(null, 400, message);
    }

    /** Returns why the request is invalid, or null if it is valid. */
    static String validate(TransferRequest r) {
        if (r == null) return "Request body is required";
        if (r.fromAccountId() == null || r.toAccountId() == null || r.amount() == null) {
            return "'fromAccountId', 'toAccountId' and 'amount' are required";
        }
        if (r.fromAccountId().equals(r.toAccountId())) return "Cannot transfer to the same account";
        if (r.amount().isNaN() || r.amount().isInfinite() || r.amount() <= 0) {
            return "'amount' must be greater than 0";
        }
        BigDecimal amount = BigDecimal.valueOf(r.amount());
        if (amount.stripTrailingZeros().scale() > 2) return "'amount' can have at most 2 decimals";
        if (amount.precision() - amount.scale() > 17) return "'amount' is too large";
        return null;
    }

    /** Logs a failed call in its own database transaction. */
    private void logFailure(TransferRequest request, int status, String message) {
        try (Connection c = db.getConnection()) {
            transactions.record(c, request, Transaction.Result.FAILED, status, message);
        } catch (SQLException e) {
            throw new DatabaseException("Could not log transfer", e);
        }
    }
}
