package org.example.accounts;

/** Unchecked wrapper for {@link java.sql.SQLException}. */
public class DatabaseException extends RuntimeException {

    public DatabaseException(String message, Throwable cause) {
        super(message, cause);
    }
}
