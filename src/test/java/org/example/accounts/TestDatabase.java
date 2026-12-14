package org.example.accounts;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.UUID;

/** A fresh, empty in-memory H2 database per test, with the real schema. */
final class TestDatabase {

    private TestDatabase() {
    }

    static Database create() {
        return new Database("jdbc:h2:mem:test-" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1");
    }

    /** Drops the in-memory database and closes the pool. */
    static void destroy(Database db) {
        try (Connection c = db.getConnection(); Statement s = c.createStatement()) {
            s.execute("SHUTDOWN");
        } catch (SQLException ignored) {
            // already gone
        }
        db.close();
    }
}
