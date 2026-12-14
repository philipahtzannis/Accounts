package org.example.accounts;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Accounts, stored in the {@code accounts} table. */
public class AccountRepository {

    private static final String COLUMNS = "id, owner, balance, created_at";

    private final Database db;

    public AccountRepository(Database db) {
        this.db = db;
    }

    public List<Account> findAll() {
        try (Connection c = db.getConnection();
             PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM accounts ORDER BY id");
             ResultSet rs = ps.executeQuery()) {
            List<Account> result = new ArrayList<>();
            while (rs.next()) result.add(map(rs));
            return result;
        } catch (SQLException e) {
            throw new DatabaseException("Could not list accounts", e);
        }
    }

    public Optional<Account> findById(long id) {
        try (Connection c = db.getConnection()) {
            return findById(c, id);
        } catch (SQLException e) {
            throw new DatabaseException("Could not read account " + id, e);
        }
    }

    public Account create(Account input) {
        BigDecimal balance = input.balance() == null ? BigDecimal.ZERO : input.balance();
        try (Connection c = db.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "INSERT INTO accounts (owner, balance, created_at) VALUES (?, ?, ?)",
                     Statement.RETURN_GENERATED_KEYS)) {
            ps.setString(1, input.owner());
            ps.setBigDecimal(2, balance);
            ps.setObject(3, now());
            ps.executeUpdate();
            try (ResultSet keys = ps.getGeneratedKeys()) {
                keys.next();
                return findById(c, keys.getLong(1)).orElseThrow();
            }
        } catch (SQLException e) {
            throw new DatabaseException("Could not create account", e);
        }
    }

    public Optional<Account> update(long id, Account input) {
        try (Connection c = db.getConnection();
             PreparedStatement ps = c.prepareStatement(
                     "UPDATE accounts SET owner = ?, balance = COALESCE(?, balance) WHERE id = ?")) {
            ps.setString(1, input.owner());
            ps.setBigDecimal(2, input.balance());
            ps.setLong(3, id);
            return ps.executeUpdate() == 0 ? Optional.empty() : findById(c, id);
        } catch (SQLException e) {
            throw new DatabaseException("Could not update account " + id, e);
        }
    }

    public boolean delete(long id) {
        try (Connection c = db.getConnection();
             PreparedStatement ps = c.prepareStatement("DELETE FROM accounts WHERE id = ?")) {
            ps.setLong(1, id);
            return ps.executeUpdate() > 0;
        } catch (SQLException e) {
            throw new DatabaseException("Could not delete account " + id, e);
        }
    }

    /**
     * Moves {@code amount} from one account to another, on the caller's connection, so it is
     * part of the caller's database transaction. Both rows are locked (lowest id first, so two
     * opposite transfers can't deadlock) until the caller commits or rolls back.
     *
     * @return the source and destination accounts with their new balances, in that order
     * @throws TransferException 404 if an account is missing, 409 if funds are insufficient
     */
    public List<Account> transfer(Connection c, long fromId, long toId, BigDecimal amount) throws SQLException {
        Account from = null;
        Account to = null;
        try (PreparedStatement ps = c.prepareStatement(
                "SELECT " + COLUMNS + " FROM accounts WHERE id IN (?, ?) ORDER BY id FOR UPDATE")) {
            ps.setLong(1, fromId);
            ps.setLong(2, toId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Account a = map(rs);
                    if (a.id() == fromId) from = a;
                    else to = a;
                }
            }
        }
        if (from == null) throw new TransferException(404, "Account " + fromId + " not found");
        if (to == null) throw new TransferException(404, "Account " + toId + " not found");
        if (from.balance().compareTo(amount) < 0) {
            throw new TransferException(409, "Insufficient funds in account " + fromId);
        }

        Account newFrom = new Account(from.id(), from.owner(), from.balance().subtract(amount), from.createdAt());
        Account newTo = new Account(to.id(), to.owner(), to.balance().add(amount), to.createdAt());
        try (PreparedStatement ps = c.prepareStatement("UPDATE accounts SET balance = ? WHERE id = ?")) {
            for (Account a : List.of(newFrom, newTo)) {
                ps.setBigDecimal(1, a.balance());
                ps.setLong(2, a.id());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return List.of(newFrom, newTo);
    }

    private Optional<Account> findById(Connection c, long id) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement("SELECT " + COLUMNS + " FROM accounts WHERE id = ?")) {
            ps.setLong(1, id);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? Optional.of(map(rs)) : Optional.empty();
            }
        }
    }

    private static Account map(ResultSet rs) throws SQLException {
        return new Account(
                rs.getLong("id"),
                rs.getString("owner"),
                rs.getBigDecimal("balance"),
                rs.getObject("created_at", OffsetDateTime.class).toInstant());
    }

    static OffsetDateTime now() {
        return OffsetDateTime.ofInstant(Instant.now(), ZoneOffset.UTC);
    }
}
