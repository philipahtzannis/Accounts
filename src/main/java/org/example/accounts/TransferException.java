package org.example.accounts;

/** A transfer that cannot be carried out; {@code status} is the HTTP status to answer with. */
public class TransferException extends RuntimeException {

    private final int status;

    public TransferException(int status, String message) {
        super(message);
        this.status = status;
    }

    public int status() {
        return status;
    }
}
