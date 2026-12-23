package com.example.erp.it;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import org.junit.Before;
import org.junit.Test;

/**
 * Schema setup over TCP against the H2 server container in Oracle mode.
 */
public class SchemaIT {

    @Before
    public void serverIsUp() throws Exception {
        try (Connection c = DbWait.connect()) {
            assertTrue(c.isValid(5));
        }
    }

    private static int count(String sql) throws Exception {
        try (Connection c = DbWait.connect();
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            assertTrue("no row for " + sql, rs.next());
            return rs.getInt(1);
        }
    }

    private static int userTables() throws Exception {
        return count("SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC'");
    }

    private static void emptyDatabase() throws SQLException, InterruptedException {
        try (Connection c = DbWait.connect(); Statement st = c.createStatement()) {
            st.execute("DROP ALL OBJECTS");
        }
    }

    @Test
    public void resetOnFreshDatabaseCreatesSchema() throws Exception {
        emptyDatabase();
        assertEquals(0, userTables());

        DbWait.Result r = DbWait.cli("init-db", "--reset");
        assertEquals(r.err, 0, r.code);
        assertEquals(10, userTables());
        assertEquals(0, count("SELECT COUNT(*) FROM machines"));
    }

    @Test
    public void resetTwiceInARowSucceedsAndClearsData() throws Exception {
        DbWait.Result r = DbWait.cli("init-db", "--reset");
        assertEquals(r.err, 0, r.code);
        r = DbWait.cli("seed");
        assertEquals(r.err, 0, r.code);
        assertEquals(4, count("SELECT COUNT(*) FROM machines"));

        r = DbWait.cli("init-db", "--reset");
        assertEquals(r.err, 0, r.code);
        r = DbWait.cli("init-db", "--reset");
        assertEquals(r.err, 0, r.code);
        assertEquals(10, userTables());
        assertEquals(0, count("SELECT COUNT(*) FROM machines"));
    }

    @Test
    public void initWithoutResetOnExistingSchemaIsDataError() throws Exception {
        DbWait.Result r = DbWait.cli("init-db", "--reset");
        assertEquals(r.err, 0, r.code);
        r = DbWait.cli("init-db");
        assertEquals(2, r.code);
        assertEquals(10, userTables());
    }
}
