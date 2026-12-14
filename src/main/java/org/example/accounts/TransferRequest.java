package org.example.accounts;

/** Body of POST /api/accounts/transfer. */
public record TransferRequest(Long fromAccountId, Long toAccountId, Double amount) {
}
