package org.example.accounts;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/** Tests the transfer log against a real in-memory H2 database. */
class TransactionRepositoryTest {

    private Database db;
    private TransactionRepository transactions;

    @BeforeEach
    void setUp() {
        db = TestDatabase.create();
        transactions = new TransactionRepository(db);
    }

    @AfterEach
    void tearDown() {
        TestDatabase.destroy(db);
    }

    private void record(TransferRequest request, Transaction.Result result, int status, String message)
            throws Exception {
        try (Connection c = db.getConnection()) {
            transactions.record(c, request, result, status, message);
        }
    }

    @Test
    void storesSuccessfulTransfer() throws Exception {
        Instant before = Instant.now().minusSeconds(1);

        record(new TransferRequest(1L, 2L, 25.5), Transaction.Result.SUCCESS, 200, null);

        Transaction tx = transactions.findAll().get(0);
        assertEquals(1L, tx.id());
        assertEquals(1L, tx.fromAccountId());
        assertEquals(2L, tx.toAccountId());
        assertEquals(25.5, tx.amount());
        assertEquals(Transaction.Result.SUCCESS, tx.result());
        assertEquals(200, tx.httpStatus());
        assertNull(tx.message());
        assertFalse(tx.createdAt().isBefore(before));
    }

    @Test
    void storesFailedTransferWithMissingFields() throws Exception {
        record(new TransferRequest(1L, null, null), Transaction.Result.FAILED, 400, "fields missing");
        record(null, Transaction.Result.FAILED, 400, "Invalid JSON");

        List<Transaction> all = transactions.findAll();
        assertEquals(2, all.size());
        assertEquals(1L, all.get(0).fromAccountId());
        assertNull(all.get(0).toAccountId());
        assertNull(all.get(0).amount());
        assertEquals("fields missing", all.get(0).message());
        assertNull(all.get(1).fromAccountId());
        assertEquals(Transaction.Result.FAILED, all.get(1).result());
    }

    @Test
    void longMessagesAreCut() throws Exception {
        record(null, Transaction.Result.FAILED, 400, "x".repeat(5000));

        assertEquals(1000, transactions.findAll().get(0).message().length());
    }

    @Test
    void findAllReturnsOldestFirst() throws Exception {
        record(new TransferRequest(1L, 2L, 1.0), Transaction.Result.SUCCESS, 200, null);
        record(new TransferRequest(2L, 1L, 2.0), Transaction.Result.FAILED, 409, "no money");

        assertEquals(List.of(1L, 2L), transactions.findAll().stream().map(Transaction::id).toList());
    }

    @Test
    void oldTransactionsTableIsRenamedToTransfersKeepingRows(@TempDir Path dir) throws Exception {
        String url = "jdbc:h2:" + dir.resolve("old").toAbsolutePath();

        // A database as it was before the rename
        try (Connection c = DriverManager.getConnection(url, "sa", ""); Statement s = c.createStatement()) {
            s.execute("CREATE TABLE transactions (id BIGINT AUTO_INCREMENT PRIMARY KEY, from_account_id BIGINT, "
                    + "to_account_id BIGINT, amount DOUBLE PRECISION, result VARCHAR(10) NOT NULL, "
                    + "http_status INT NOT NULL, message VARCHAR(1000), created_at TIMESTAMP WITH TIME ZONE NOT NULL)");
            s.execute("CREATE INDEX idx_transactions_from ON transactions (from_account_id)");
            s.execute("CREATE INDEX idx_transactions_to ON transactions (to_account_id)");
            s.execute("INSERT INTO transactions (from_account_id, to_account_id, amount, result, http_status, created_at) "
                    + "VALUES (1, 2, 25.5, 'SUCCESS', 200, CURRENT_TIMESTAMP)");
        }

        // Opening it twice: the first run renames, the second must not fail
        for (int run = 0; run < 2; run++) {
            try (Database migrated = new Database(url)) {
                List<Transaction> rows = new TransactionRepository(migrated).findAll();
                assertEquals(1, rows.size(), "the old row is kept");
                assertEquals(25.5, rows.get(0).amount());

                try (Connection c = migrated.getConnection(); Statement s = c.createStatement();
                     ResultSet rs = s.executeQuery("SELECT LISTAGG(TABLE_NAME, ',') WITHIN GROUP (ORDER BY TABLE_NAME) "
                             + "FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'");
                     ResultSet idx = c.createStatement().executeQuery(
                             "SELECT LISTAGG(INDEX_NAME, ',') WITHIN GROUP (ORDER BY INDEX_NAME) "
                                     + "FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_NAME = 'TRANSFERS' "
                                     + "AND INDEX_TYPE_NAME <> 'PRIMARY KEY'")) {
                    rs.next();
                    assertEquals("ACCOUNTS,TRANSFERS", rs.getString(1));
                    idx.next();
                    assertEquals("IDX_TRANSFERS_FROM,IDX_TRANSFERS_TO", idx.getString(1), "no duplicate indexes");
                }
            }
        }
    }
}
