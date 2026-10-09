package com.example.erp.db;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import com.example.erp.config.AppConfig;

/**
 * Opens JDBC connections from {@code db.url}, {@code db.username} and
 * {@code db.password}. Connections come back with autocommit off; the caller
 * owns the transaction and must close the connection.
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
        Connection c = DriverManager.getConnection(url, user, password);
        try {
            c.setAutoCommit(false);
        } catch (SQLException e) {
            c.close();
            throw e;
        }
        return c;
    }
}
