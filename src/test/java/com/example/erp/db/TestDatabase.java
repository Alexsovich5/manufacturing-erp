package com.example.erp.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Opens a private in-memory H2 database in Oracle mode for a single test.
 */
public final class TestDatabase {

    private TestDatabase() {
    }

    /** A fresh, empty database (no schema), autocommit off. */
    public static Connection openEmpty() throws SQLException {
        String url = "jdbc:h2:mem:" + UUID.randomUUID() + ";MODE=Oracle;DB_CLOSE_DELAY=-1";
        Connection c = DriverManager.getConnection(url, "sa", "");
        c.setAutoCommit(false);
        return c;
    }

    /** A fresh database with sql/schema.sql applied and committed, autocommit off. */
    public static Connection open() throws SQLException {
        Connection c = openEmpty();
        SchemaLoader.apply(c, "schema.sql");
        c.commit();
        return c;
    }

    /** Closes the connection and discards the in-memory database. */
    public static void close(Connection c) throws SQLException {
        if (c == null || c.isClosed()) {
            return;
        }
        c.rollback();
        c.createStatement().execute("SHUTDOWN");
        c.close();
    }
}
