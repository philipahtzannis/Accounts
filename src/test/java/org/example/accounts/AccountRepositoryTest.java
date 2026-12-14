package org.example.accounts;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Tests the real in-memory account store: the create, list and transfer logic itself.
 * The transaction store is a Mockito mock, so the tests can check when transfers are stored.
 */
@ExtendWith(MockitoExtension.class)
class AccountRepositoryTest {

    @Mock private TransactionRepository transactions;

    private AccountRepository repo;

    @BeforeEach
    void setUp() {
        repo = new AccountRepository(transactions);
    }

    private Account create(String owner, String balance) {
        return repo.create(new Account(null, owner, balance == null ? null : new BigDecimal(balance), null));
    }

    private BigDecimal balanceOf(long id) {
        return repo.findById(id).orElseThrow().balance();
    }

    @Test
    void createAssignsIdsStartingBalanceAndTimestamp() {
        Account alice = create("Alice", null);
        Account bob = create("Bob", null);

        assertEquals(1L, alice.id());
        assertEquals(2L, bob.id());
        assertEquals(BigDecimal.ZERO, alice.balance());
        assertNotNull(alice.createdAt());
    }

    @Test
    void listReturnsEveryAccount() {
        assertEquals(List.of(), repo.findAll());

        create("Alice", null);
        create("Bob", null);

        assertEquals(List.of("Alice", "Bob"),
                repo.findAll().stream().map(Account::owner).sorted().toList());
    }

    @Test
    void transferMovesMoney() {
        long from = create("Alice", "100").id();
        long to = create("Bob", "10").id();

        List<Account> result = repo.transfer(from, to, new BigDecimal("25.50"));

        assertEquals(0, new BigDecimal("74.50").compareTo(result.get(0).balance()));
        assertEquals(0, new BigDecimal("35.50").compareTo(result.get(1).balance()));
        assertEquals(0, new BigDecimal("74.50").compareTo(balanceOf(from)));
        assertEquals(0, new BigDecimal("35.50").compareTo(balanceOf(to)));
    }

    @Test
    void transferOfWholeBalanceIsAllowed() {
        long from = create("Alice", "50").id();
        long to = create("Bob", null).id();

        repo.transfer(from, to, new BigDecimal("50"));

        assertEquals(0, balanceOf(from).signum());
    }

    @Test
    void insufficientFundsThrows409AndChangesNothing() {
        long from = create("Alice", "10").id();
        long to = create("Bob", "0").id();

        TransferException e = assertThrows(TransferException.class,
                () -> repo.transfer(from, to, new BigDecimal("10.01")));

        assertEquals(409, e.status());
        assertEquals(0, new BigDecimal("10").compareTo(balanceOf(from)));
        assertEquals(0, balanceOf(to).signum());
    }

    @Test
    void unknownAccountThrows404() {
        long alice = create("Alice", "10").id();

        assertEquals(404, assertThrows(TransferException.class,
                () -> repo.transfer(alice, 99, BigDecimal.ONE)).status());
        assertEquals(404, assertThrows(TransferException.class,
                () -> repo.transfer(99, alice, BigDecimal.ONE)).status());
        assertEquals(0, BigDecimal.TEN.compareTo(balanceOf(alice)));
    }

    // ---- transaction storage -------------------------------------------------------------

    @Test
    void successfulTransferStoresTransaction() {
        long from = create("Alice", "100").id();
        long to = create("Bob", null).id();

        repo.transfer(from, to, new BigDecimal("25.50"));

        verify(transactions).record(from, to, new BigDecimal("25.50"));
    }

    @Test
    void everyTransferStoresItsOwnTransaction() {
        long from = create("Alice", "100").id();
        long to = create("Bob", null).id();

        repo.transfer(from, to, new BigDecimal("10"));
        repo.transfer(to, from, new BigDecimal("4"));

        verify(transactions).record(from, to, new BigDecimal("10"));
        verify(transactions).record(to, from, new BigDecimal("4"));
    }

    @Test
    void failedTransferStoresNoTransaction() {
        long from = create("Alice", "10").id();
        long to = create("Bob", null).id();

        assertThrows(TransferException.class, () -> repo.transfer(from, to, new BigDecimal("50")));
        assertThrows(TransferException.class, () -> repo.transfer(from, 99, BigDecimal.ONE));

        verify(transactions, never()).record(anyLong(), anyLong(), any());
    }

    @Test
    void creatingAccountsStoresNoTransaction() {
        create("Alice", "100");

        verifyNoInteractions(transactions);
    }

    @Test
    void ifStoringTheTransactionFailsNoMoneyMoves() {
        long from = create("Alice", "100").id();
        long to = create("Bob", null).id();
        when(transactions.record(anyLong(), anyLong(), any())).thenThrow(new IllegalStateException("store down"));

        assertThrows(IllegalStateException.class, () -> repo.transfer(from, to, new BigDecimal("25")));

        assertEquals(0, new BigDecimal("100").compareTo(balanceOf(from)));
        assertEquals(0, balanceOf(to).signum());
    }
}
