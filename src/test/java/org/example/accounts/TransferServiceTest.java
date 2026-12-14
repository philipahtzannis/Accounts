package org.example.accounts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.sql.SQLException;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.spy;

/**
 * Tests TRANSFER end to end against a real in-memory H2 database: balances change only on
 * success, and every call, successful or not, leaves one row in the transfers table.
 */
class TransferServiceTest {

    private Database db;
    private AccountRepository accounts;
    private TransactionRepository transactions;
    private TransferService service;

    private long alice;
    private long bob;

    @BeforeEach
    void setUp() {
        db = TestDatabase.create();
        accounts = new AccountRepository(db);
        transactions = new TransactionRepository(db);
        service = new TransferService(db, accounts, transactions);

        alice = accounts.create(new Account(null, "Alice", new BigDecimal("100"), null)).id();
        bob = accounts.create(new Account(null, "Bob", null, null)).id();
    }

    @AfterEach
    void tearDown() {
        TestDatabase.destroy(db);
    }

    private BigDecimal balanceOf(long id) {
        return accounts.findById(id).orElseThrow().balance();
    }

    private void assertBalances(String expectedAlice, String expectedBob) {
        assertEquals(0, new BigDecimal(expectedAlice).compareTo(balanceOf(alice)), "Alice's balance");
        assertEquals(0, new BigDecimal(expectedBob).compareTo(balanceOf(bob)), "Bob's balance");
    }

    /** Asserts that the request failed with {@code status}, and that the failure was logged. */
    private Transaction assertFailedAndLogged(TransferRequest request, int status, String message) {
        TransferException e = assertThrows(TransferException.class, () -> service.transfer(request));
        assertEquals(status, e.status());
        assertEquals(message, e.getMessage());

        List<Transaction> log = transactions.findAll();
        assertEquals(1, log.size(), "exactly one transaction is logged per call");
        Transaction tx = log.get(0);
        assertEquals(Transaction.Result.FAILED, tx.result());
        assertEquals(status, tx.httpStatus());
        assertEquals(message, tx.message());
        return tx;
    }

    // ---- success -------------------------------------------------------------------------

    @Test
    void successMovesMoneyAndLogsSuccess() {
        List<Account> result = service.transfer(new TransferRequest(alice, bob, 25.50));

        assertEquals(0, new BigDecimal("74.50").compareTo(result.get(0).balance()));
        assertBalances("74.50", "25.50");

        List<Transaction> log = transactions.findAll();
        assertEquals(1, log.size());
        Transaction tx = log.get(0);
        assertEquals(alice, tx.fromAccountId());
        assertEquals(bob, tx.toAccountId());
        assertEquals(25.5, tx.amount());
        assertEquals(Transaction.Result.SUCCESS, tx.result());
        assertEquals(200, tx.httpStatus());
        assertNull(tx.message());
    }

    @Test
    void everyCallIsLoggedInOrder() {
        service.transfer(new TransferRequest(alice, bob, 10.0));
        assertThrows(TransferException.class, () -> service.transfer(new TransferRequest(bob, alice, 500.0)));
        service.transfer(new TransferRequest(bob, alice, 4.0));

        assertEquals(
                List.of(Transaction.Result.SUCCESS, Transaction.Result.FAILED, Transaction.Result.SUCCESS),
                transactions.findAll().stream().map(Transaction::result).toList());
        assertBalances("94", "6");
    }

    // ---- failures are logged and change nothing ------------------------------------------

    @Test
    void insufficientFundsIsLogged() {
        Transaction tx = assertFailedAndLogged(new TransferRequest(alice, bob, 100.01), 409,
                "Insufficient funds in account " + alice);

        assertEquals(100.01, tx.amount());
        assertBalances("100", "0");
    }

    @Test
    void unknownAccountIsLogged() {
        Transaction tx = assertFailedAndLogged(new TransferRequest(alice, 99L, 1.0), 404, "Account 99 not found");

        assertEquals(99L, tx.toAccountId());
        assertBalances("100", "0");
    }

    @Test
    void missingFieldIsLogged() {
        Transaction tx = assertFailedAndLogged(new TransferRequest(alice, null, 5.0), 400,
                "'fromAccountId', 'toAccountId' and 'amount' are required");

        assertEquals(alice, tx.fromAccountId());
        assertNull(tx.toAccountId());
    }

    @Test
    void emptyBodyIsLogged() {
        assertFailedAndLogged(null, 400, "Request body is required");
    }

    @Test
    void sameAccountIsLogged() {
        assertFailedAndLogged(new TransferRequest(alice, alice, 5.0), 400, "Cannot transfer to the same account");
    }

    @Test
    void nonPositiveAmountIsLogged() {
        assertFailedAndLogged(new TransferRequest(alice, bob, 0.0), 400, "'amount' must be greater than 0");
    }

    @Test
    void moreThanTwoDecimalsIsLogged() {
        assertFailedAndLogged(new TransferRequest(alice, bob, 0.001), 400, "'amount' can have at most 2 decimals");
        assertBalances("100", "0");
    }

    @Test
    void tooLargeAmountIsLogged() {
        assertFailedAndLogged(new TransferRequest(alice, bob, 1e20), 400, "'amount' is too large");
    }

    @Test
    void unreadableRequestIsLogged() {
        service.recordUnreadableRequest("Invalid JSON: oops");

        Transaction tx = transactions.findAll().get(0);
        assertEquals(Transaction.Result.FAILED, tx.result());
        assertEquals(400, tx.httpStatus());
        assertEquals("Invalid JSON: oops", tx.message());
        assertNull(tx.fromAccountId());
    }

    // ---- database errors -----------------------------------------------------------------

    @Test
    void ifLoggingTheSuccessFailsTheTransferIsUndoneAndLoggedAsFailed() throws SQLException {
        // A spy on the real log store: saving the SUCCESS row fails, everything else works
        TransactionRepository flaky = spy(transactions);
        doThrow(new SQLException("disk full"))
                .when(flaky).record(any(), any(), eq(Transaction.Result.SUCCESS), anyInt(), any());
        doCallRealMethod()
                .when(flaky).record(any(), any(), eq(Transaction.Result.FAILED), anyInt(), any());
        TransferService service = new TransferService(db, accounts, flaky);

        assertThrows(DatabaseException.class, () -> service.transfer(new TransferRequest(alice, bob, 25.0)));

        assertBalances("100", "0");
        Transaction tx = transactions.findAll().get(0);
        assertEquals(Transaction.Result.FAILED, tx.result());
        assertEquals(500, tx.httpStatus());
        assertTrue(tx.message().contains("disk full"), tx.message());
    }

    // ---- concurrency ---------------------------------------------------------------------

    @Test
    void concurrentTransfersKeepTotalAndLogEveryCall() {
        accounts.update(bob, new Account(null, "Bob", new BigDecimal("100"), null));
        int calls = 200;

        try (ExecutorService pool = Executors.newFixedThreadPool(8)) {
            IntStream.range(0, calls).forEach(i -> pool.submit(() -> {
                try {
                    if (i % 2 == 0) service.transfer(new TransferRequest(alice, bob, 3.0));
                    else service.transfer(new TransferRequest(bob, alice, 2.0));
                } catch (TransferException ignored) {
                    // running out of money is fine; it is still logged
                }
            }));
        }

        assertEquals(0, new BigDecimal("200").compareTo(balanceOf(alice).add(balanceOf(bob))),
                "no money is created or lost");
        List<Transaction> log = transactions.findAll();
        assertEquals(calls, log.size(), "every call is logged");
        assertTrue(log.stream().noneMatch(tx -> tx.httpStatus() == 500), "no lock timeouts or other errors");

        // Replaying the successful transactions must give the final balances
        BigDecimal replayedAlice = new BigDecimal("100");
        for (Transaction tx : log) {
            if (tx.result() != Transaction.Result.SUCCESS) continue;
            BigDecimal amount = BigDecimal.valueOf(tx.amount());
            replayedAlice = tx.fromAccountId() == alice ? replayedAlice.subtract(amount) : replayedAlice.add(amount);
        }
        assertEquals(0, replayedAlice.compareTo(balanceOf(alice)));
    }
}
