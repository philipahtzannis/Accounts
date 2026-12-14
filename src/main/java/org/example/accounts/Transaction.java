package org.example.accounts;

import java.time.Instant;

/**
 * One TRANSFER call and its result, as stored in the {@code transfers} table.
 * The request fields are null when the call didn't include them.
 */
public record Transaction(
        long id,
        Long fromAccountId,
        Long toAccountId,
        Double amount,
        Result result,
        int httpStatus,
        String message,
        Instant createdAt) {

    public enum Result { SUCCESS, FAILED }
}
