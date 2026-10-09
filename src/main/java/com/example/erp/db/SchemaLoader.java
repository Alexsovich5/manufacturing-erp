package com.example.erp.db;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Runs the SQL scripts shipped on the classpath under {@code /sql/}.
 * Scripts are split into statements on semicolons that are outside comments and
 * quoted text, and executed in order on the caller's connection. The loader never
 * commits or rolls back; the caller owns the transaction.
 */
public final class SchemaLoader {

    static final String SCHEMA = "schema.sql";
    static final String DROP = "drop.sql";

    /**
     * Vendor error codes meaning "table or sequence does not exist":
     * H2 42102 / 90036, Oracle ORA-00942 / ORA-02289.
     */
    private static final Set<Integer> OBJECT_NOT_FOUND =
            Collections.unmodifiableSet(new HashSet<Integer>(Arrays.asList(42102, 90036, 942, 2289)));

    private SchemaLoader() {
    }

    /** Executes every statement of {@code /sql/<name>}; any error is thrown. */
    public static void apply(Connection conn, String name) throws SQLException {
        run(conn, name, false);
    }

    /** Drops all schema objects (missing ones are skipped) and recreates them. */
    public static void reset(Connection conn) throws SQLException {
        applyIgnoringMissing(conn, DROP);
        apply(conn, SCHEMA);
    }

    /** Like {@link #apply} but skips statements that fail because their object does not exist. */
    static void applyIgnoringMissing(Connection conn, String name) throws SQLException {
        run(conn, name, true);
    }

    private static void run(Connection conn, String name, boolean ignoreMissing) throws SQLException {
        List<String> statements = split(read(name));
        try (Statement st = conn.createStatement()) {
            for (String sql : statements) {
                try {
                    st.execute(sql);
                } catch (SQLException e) {
                    if (!(ignoreMissing && OBJECT_NOT_FOUND.contains(e.getErrorCode()))) {
                        throw e;
                    }
                }
            }
        }
    }

    private static String read(String name) throws SQLException {
        String path = "/sql/" + name;
        try (InputStream in = SchemaLoader.class.getResourceAsStream(path)) {
            if (in == null) {
                throw new SQLException("SQL script not found on classpath: " + path);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) {
                out.write(buf, 0, n);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new SQLException("Cannot read SQL script " + path, e);
        }
    }

    /**
     * Splits a script into statements. Line comments ({@code --}) and block comments
     * are removed; semicolons inside single-quoted literals
     * or double-quoted identifiers do not end a statement. Blank statements are dropped.
     */
    static List<String> split(String script) {
        List<String> result = new ArrayList<String>();
        StringBuilder current = new StringBuilder();
        int len = script.length();
        int i = 0;
        while (i < len) {
            char c = script.charAt(i);
            char next = i + 1 < len ? script.charAt(i + 1) : '\0';
            if (c == '-' && next == '-') {
                int eol = script.indexOf('\n', i);
                i = eol < 0 ? len : eol;
                current.append(' ');
            } else if (c == '/' && next == '*') {
                int end = script.indexOf("*/", i + 2);
                i = end < 0 ? len : end + 2;
                current.append(' ');
            } else if (c == '\'' || c == '"') {
                int j = i + 1;
                while (j < len) {
                    if (script.charAt(j) == c) {
                        if (j + 1 < len && script.charAt(j + 1) == c) {
                            j += 2;
                            continue;
                        }
                        break;
                    }
                    j++;
                }
                int end = Math.min(j + 1, len);
                current.append(script, i, end);
                i = end;
            } else if (c == ';') {
                addIfNotBlank(result, current);
                current.setLength(0);
                i++;
            } else {
                current.append(c);
                i++;
            }
        }
        addIfNotBlank(result, current);
        return result;
    }

    private static void addIfNotBlank(List<String> result, StringBuilder sb) {
        String sql = sb.toString().trim();
        if (!sql.isEmpty()) {
            result.add(sql);
        }
    }
}
