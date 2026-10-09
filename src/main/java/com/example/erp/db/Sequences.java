package com.example.erp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.regex.Pattern;

/**
 * Reads the next value of a database sequence with {@code SELECT <name>.NEXTVAL FROM dual},
 * which works on Oracle and on H2 in Oracle mode.
 */
public final class Sequences {

    private static final Pattern IDENTIFIER = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,29}");

    private Sequences() {
    }

    public static long next(Connection conn, String sequenceName) throws SQLException {
        if (sequenceName == null || !IDENTIFIER.matcher(sequenceName).matches()) {
            throw new IllegalArgumentException("Not a sequence name: " + sequenceName);
        }
        try (PreparedStatement ps = conn.prepareStatement("SELECT " + sequenceName + ".NEXTVAL FROM dual");
             ResultSet rs = ps.executeQuery()) {
            if (!rs.next()) {
                throw new SQLException("Sequence " + sequenceName + " returned no value");
            }
            return rs.getLong(1);
        }
    }
}
