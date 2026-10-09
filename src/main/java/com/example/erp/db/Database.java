package com.example.erp.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import com.example.erp.config.AppConfig;
import com.example.erp.config.Redaction;

/**
 * Opens JDBC connections from {@code db.url}, {@code db.username} and
 * {@code db.password}. Connections come back with autocommit off; the caller
 * owns the transaction and must close the connection.
 *
 * <p>A failed connect is reported without the password or any credentials embedded in
 * the URL; the driver's exception is not chained, only its SQL state and vendor code are
 * kept.
 */
public class Database {

    private final AppConfig config;

    public Database(AppConfig config) {
        this.config = config;
    }

    public Connection open() throws SQLException {
        String url = config.get("db.url");
        String user = config.get("db.username");
        String password = config.get("db.password", "");
        Connection c;
        try {
            c = DriverManager.getConnection(url, user, password);
        } catch (SQLException e) {
            String detail = e.getMessage() == null ? e.getClass().getSimpleName()
                    : e.getMessage().replace(url, Redaction.url(url));
            throw new SQLException("Cannot connect to " + Redaction.url(url) + ": "
                    + Redaction.scrub(detail, password), e.getSQLState(), e.getErrorCode());
        }
        try {
            c.setAutoCommit(false);
        } catch (SQLException e) {
            c.close();
            throw e;
        }
        return c;
    }
}
