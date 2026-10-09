package com.example.erp.it;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;

import com.example.erp.cli.Main;

/**
 * Helpers shared by the integration tests: the database URL handed in through the
 * {@code db.url} system property, a connection that waits for the H2 server container to
 * accept clients, and a way to run CLI commands through {@link Main#run}.
 */
final class DbWait {

    /** Configuration file used by the CLI; {@code db.url} is overridden by the system property. */
    static final String CONFIG = "config/application.properties";
    static final long TIMEOUT_MILLIS = 30000L;
    private static final long PAUSE_MILLIS = 500L;

    private DbWait() {
    }

    /** The integration database URL; fails when it is missing or points at the demo database. */
    static String url() {
        String url = System.getProperty("db.url");
        if (url == null || !url.startsWith("jdbc:") || url.contains("${")) {
            throw new IllegalStateException("System property db.url (from ERP_IT_DB_URL) is not set: " + url);
        }
        if (url.matches("(?i).*/erp(;.*)?$")) {
            throw new IllegalStateException("Integration tests must not use the demo database: " + url);
        }
        return url;
    }

    static String user() {
        return "erp_user";
    }

    static String password() {
        String p = System.getenv("DB_PASSWORD");
        return p == null ? "" : p;
    }

    /** Connects to {@link #url()}, retrying for up to {@link #TIMEOUT_MILLIS} while the server starts. */
    static Connection connect() throws SQLException, InterruptedException {
        long deadline = System.currentTimeMillis() + TIMEOUT_MILLIS;
        SQLException last;
        do {
            try {
                return DriverManager.getConnection(url(), user(), password());
            } catch (SQLException e) {
                last = e;
            }
            Thread.sleep(PAUSE_MILLIS);
        } while (System.currentTimeMillis() < deadline);
        throw last;
    }

    /** Output of one CLI invocation. */
    static final class Result {
        final int code;
        final String out;
        final String err;

        Result(int code, String out, String err) {
            this.code = code;
            this.out = out;
            this.err = err;
        }
    }

    /** Runs a CLI command with {@code -c config/application.properties}. */
    static Result cli(String... args) throws UnsupportedEncodingException {
        String[] full = new String[args.length + 2];
        full[0] = "-c";
        full[1] = CONFIG;
        System.arraycopy(args, 0, full, 2, args.length);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ByteArrayOutputStream e = new ByteArrayOutputStream();
        int code = new Main().run(full, new PrintStream(o, true, "UTF-8"), new PrintStream(e, true, "UTF-8"));
        return new Result(code, new String(o.toByteArray(), StandardCharsets.UTF_8),
                new String(e.toByteArray(), StandardCharsets.UTF_8));
    }
}
