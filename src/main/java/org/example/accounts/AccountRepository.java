package org.example.accounts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Thread-safe in-memory store. Swap for a database later.
 * Writes are synchronized so a transfer's debit and credit happen together.
 */
public class AccountRepository {

    private final Map<Long, Account> accounts = new ConcurrentHashMap<>();
    private final AtomicLong nextId = new AtomicLong(1);
    private final TransactionRepository transactions;

    public AccountRepository(TransactionRepository transactions) {
        this.transactions = transactions;
    }

    public List<Account> findAll() {
        return new ArrayList<>(accounts.values());
    }

    public Optional<Account> findById(long id) {
        return Optional.ofNullable(accounts.get(id));
    }

    public synchronized Account create(Account input) {
        Account saved = input.withId(nextId.getAndIncrement(), Instant.now());
        accounts.put(saved.id(), saved);
        return saved;
    }

    public synchronized Optional<Account> update(long id, Account input) {
        return Optional.ofNullable(accounts.computeIfPresent(id,
                (k, existing) -> new Account(id, input.owner(),
                        input.balance() == null ? existing.balance() : input.balance(),
                        existing.createdAt())));
    }

    public synchronized boolean delete(long id) {
        return accounts.remove(id) != null;
    }

    /**
     * Moves {@code amount} from one account to another and stores the transaction.
     * The transaction is stored before the balances change, so if storing it fails,
     * no money moves; a failed transfer stores no transaction.
     *
     * @return the source and destination accounts with their new balances, in that order
     * @throws TransferException 404 if an account is missing, 409 if funds are insufficient
     */
    public synchronized List<Account> transfer(long fromId, long toId, BigDecimal amount) {
        Account from = accounts.get(fromId);
        if (from == null) throw new TransferException(404, "Account " + fromId + " not found");
        Account to = accounts.get(toId);
        if (to == null) throw new TransferException(404, "Account " + toId + " not found");
        if (from.balance().compareTo(amount) < 0) {
            throw new TransferException(409, "Insufficient funds in account " + fromId);
        }

        Account newFrom = new Account(from.id(), from.owner(), from.balance().subtract(amount), from.createdAt());
        Account newTo = new Account(to.id(), to.owner(), to.balance().add(amount), to.createdAt());
        transactions.record(fromId, toId, amount);
        accounts.put(fromId, newFrom);
        accounts.put(toId, newTo);
        return List.of(newFrom, newTo);
    }
}
