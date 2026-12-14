package org.example.accounts;

import java.math.BigDecimal;
import java.time.Instant;

/** An account. Jackson serializes records to/from JSON using their component names. */
public record Account(Long id, String owner, BigDecimal balance, Instant createdAt) {

    Account withId(long newId, Instant created) {
        return new Account(newId, owner, balance == null ? BigDecimal.ZERO : balance, created);
    }
}
