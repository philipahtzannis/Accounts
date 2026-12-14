package org.example.accounts;

import org.h2.jdbcx.JdbcConnectionPool;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;

/** H2 connection pool. Creates the tables from {@code schema.sql} when opened. */
public class Database implements AutoCloseable {

    /** File database in ./data, kept between restarts. */
    public static final String DEFAULT_URL = "jdbc:h2:./data/accounts";

    private final JdbcConnectionPool pool;

    public Database(String url) {
        this.pool = JdbcConnectionPool.create(url, "sa", "");
        try (Connection c = pool.getConnection(); Statement s = c.createStatement()) {
            s.execute("RUNSCRIPT FROM 'classpath:/schema.sql'");
        } catch (SQLException e) {
            pool.dispose();
            throw new DatabaseException("Could not create the database schema", e);
        }
    }

    public Connection getConnection() throws SQLException {
        return pool.getConnection();
    }

    @Override
    public void close() {
        pool.dispose();
    }
}
