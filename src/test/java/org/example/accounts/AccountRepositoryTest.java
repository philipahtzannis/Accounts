package org.example.accounts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Tests the account store against a real in-memory H2 database. */
class AccountRepositoryTest {

    private Database db;
    private AccountRepository repo;

    @BeforeEach
    void setUp() {
        db = TestDatabase.create();
        repo = new AccountRepository(db);
    }

    @AfterEach
    void tearDown() {
        TestDatabase.destroy(db);
    }

    private Account create(String owner, String balance) {
        return repo.create(new Account(null, owner, balance == null ? null : new BigDecimal(balance), null));
    }

    private BigDecimal balanceOf(long id) {
        return repo.findById(id).orElseThrow().balance();
    }

    /** Runs a transfer in its own committed database transaction. */
    private List<Account> transfer(long from, long to, String amount) throws Exception {
        try (Connection c = db.getConnection()) {
            c.setAutoCommit(false);
            try {
                List<Account> result = repo.transfer(c, from, to, new BigDecimal(amount));
                c.commit();
                return result;
            } catch (Exception e) {
                c.rollback();
                throw e;
            }
        }
    }

    @Test
    void createAssignsIdsStartingBalanceAndTimestamp() {
        Account alice = create("Alice", null);
        Account bob = create("Bob", "12.34");

        assertEquals(1L, alice.id());
        assertEquals(2L, bob.id());
        assertEquals(0, alice.balance().signum());
        assertEquals(new BigDecimal("12.34"), bob.balance());
        assertNotNull(alice.createdAt());
    }

    @Test
    void listReturnsEveryAccountInIdOrder() {
        assertEquals(List.of(), repo.findAll());

        create("Alice", null);
        create("Bob", null);

        assertEquals(List.of("Alice", "Bob"), repo.findAll().stream().map(Account::owner).toList());
    }

    @Test
    void findByIdReturnsStoredAccount() {
        Account alice = create("Alice", "5");

        assertEquals(Optional.of(alice), repo.findById(alice.id()));
        assertEquals(Optional.empty(), repo.findById(99));
    }

    @Test
    void updateChangesOwnerAndKeepsBalanceWhenNotGiven() {
        long id = create("Alice", "5").id();

        Account updated = repo.update(id, new Account(null, "Alice Smith", null, null)).orElseThrow();

        assertEquals("Alice Smith", updated.owner());
        assertEquals(0, new BigDecimal("5").compareTo(updated.balance()));
        assertTrue(repo.update(99, new Account(null, "X", null, null)).isEmpty());
    }

    @Test
    void deleteRemovesAccount() {
        long id = create("Alice", null).id();

        assertTrue(repo.delete(id));
        assertFalse(repo.delete(id));
        assertTrue(repo.findById(id).isEmpty());
    }

    @Test
    void databaseRejectsNegativeBalance() {
        assertThrows(DatabaseException.class, () -> create("Alice", "-1"));
    }

    @Test
    void transferMovesMoney() throws Exception {
        long from = create("Alice", "100").id();
        long to = create("Bob", "10").id();

        List<Account> result = transfer(from, to, "25.50");

        assertEquals(0, new BigDecimal("74.50").compareTo(result.get(0).balance()));
        assertEquals(0, new BigDecimal("35.50").compareTo(result.get(1).balance()));
        assertEquals(0, new BigDecimal("74.50").compareTo(balanceOf(from)));
        assertEquals(0, new BigDecimal("35.50").compareTo(balanceOf(to)));
    }

    @Test
    void transferFromHigherToLowerIdReturnsSourceFirst() throws Exception {
        long low = create("Alice", "0").id();
        long high = create("Bob", "10").id();

        List<Account> result = transfer(high, low, "4");

        assertEquals(high, result.get(0).id());
        assertEquals(0, new BigDecimal("6").compareTo(balanceOf(high)));
        assertEquals(0, new BigDecimal("4").compareTo(balanceOf(low)));
    }

    @Test
    void transferOfWholeBalanceIsAllowed() throws Exception {
        long from = create("Alice", "50").id();
        long to = create("Bob", null).id();

        transfer(from, to, "50");

        assertEquals(0, balanceOf(from).signum());
    }

    @Test
    void insufficientFundsThrows409AndChangesNothing() {
        long from = create("Alice", "10").id();
        long to = create("Bob", "0").id();

        TransferException e = assertThrows(TransferException.class, () -> transfer(from, to, "10.01"));

        assertEquals(409, e.status());
        assertEquals(0, new BigDecimal("10").compareTo(balanceOf(from)));
        assertEquals(0, balanceOf(to).signum());
    }

    @Test
    void unknownAccountThrows404() {
        long alice = create("Alice", "10").id();

        assertEquals(404, assertThrows(TransferException.class, () -> transfer(alice, 99, "1")).status());
        assertEquals(404, assertThrows(TransferException.class, () -> transfer(99, alice, "1")).status());
        assertEquals(0, BigDecimal.TEN.compareTo(balanceOf(alice)));
    }

    @Test
    void accountsSurviveRestart(@TempDir Path dir) {
        String url = "jdbc:h2:" + dir.resolve("accounts").toAbsolutePath();
        try (Database first = new Database(url)) {
            new AccountRepository(first).create(new Account(null, "Alice", new BigDecimal("42"), null));
        }

        try (Database second = new Database(url)) {
            List<Account> all = new AccountRepository(second).findAll();
            assertEquals(1, all.size());
            assertEquals("Alice", all.get(0).owner());
            assertEquals(0, new BigDecimal("42").compareTo(all.get(0).balance()));
        }
    }
}
