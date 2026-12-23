package com.example.erp.db;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Arrays;
import java.util.List;

import org.junit.After;
import org.junit.Test;

public class SchemaLoaderTest {

    private static final List<String> TABLES = Arrays.asList(
            "PRODUCTION_ORDERS", "MACHINES", "PRODUCTION_SCHEDULE", "MATERIAL_INVENTORY",
            "QUALITY_CHECKS", "PRODUCT_ROUTING", "BILL_OF_MATERIALS", "INVENTORY_MOVEMENTS",
            "MACHINE_SHIFTS", "MACHINE_DOWNTIME");

    private static final List<String> SEQUENCES = Arrays.asList(
            "SEQ_SCHEDULE", "SEQ_QUALITY_CHECK", "SEQ_MOVEMENT", "SEQ_DOWNTIME");

    private Connection conn;

    @After
    public void closeDatabase() throws SQLException {
        TestDatabase.close(conn);
    }

    @Test
    public void schemaCreatesAllTablesAndSequences() throws SQLException {
        conn = TestDatabase.open();
        for (String table : TABLES) {
            assertTrue("missing table " + table, tableExists(table));
        }
        for (String seq : SEQUENCES) {
            assertTrue("missing sequence " + seq, sequenceExists(seq));
        }
    }

    @Test
    public void schemaAddsNewColumnsAndMovementIndex() throws SQLException {
        conn = TestDatabase.open();
        assertTrue(columnExists("PRODUCTION_ORDERS", "PLANT"));
        assertTrue(columnExists("PRODUCTION_ORDERS", "CONFIRMED_QTY"));
        assertTrue(columnExists("PRODUCTION_ORDERS", "SOURCE"));
        assertTrue(columnExists("MATERIAL_INVENTORY", "QUANTITY_RESERVED"));
        assertTrue(columnExists("PRODUCT_ROUTING", "MINUTES_PER_UNIT"));
        assertTrue(columnExists("PRODUCT_ROUTING", "STEP_NO"));
        assertTrue(columnExists("PRODUCT_ROUTING", "SETUP_MINUTES"));
        assertTrue(columnExists("PRODUCTION_SCHEDULE", "STEP_NO"));
        assertTrue(columnExists("PRODUCTION_SCHEDULE", "SEGMENT_TYPE"));
        assertTrue(columnExists("BILL_OF_MATERIALS", "QTY_PER_UNIT"));
        for (String index : Arrays.asList("IDX_ORDERS_STATUS", "IDX_ORDERS_DUE",
                "IDX_SCHEDULE_TIME", "IDX_QUALITY_ORDER", "IDX_MOVEMENTS_MATERIAL", "IDX_DOWNTIME_MACHINE")) {
            assertTrue("missing index " + index, indexExists(index));
        }
    }

    @Test
    public void sequenceNextvalFromDualIncreases() throws SQLException {
        conn = TestDatabase.open();
        long first = nextval("seq_schedule");
        long second = nextval("seq_schedule");
        long third = nextval("seq_schedule");
        assertTrue(second > first);
        assertTrue(third > second);
    }

    @Test
    public void scheduleRejectsUnknownOrder() throws SQLException {
        conn = TestDatabase.open();
        exec("INSERT INTO machines (machine_id, machine_type) VALUES ('M1', 'LATHE')");
        try {
            exec("INSERT INTO production_schedule (schedule_id, order_id, machine_id, start_time, end_time) "
                    + "VALUES (seq_schedule.NEXTVAL, 'NOPE', 'M1', SYSTIMESTAMP, SYSTIMESTAMP)");
            fail("insert with unknown order_id must violate the foreign key");
        } catch (SQLException expected) {
            assertEquals(0, count("production_schedule"));
        }
    }

    @Test
    public void orderDefaultsApply() throws SQLException {
        conn = TestDatabase.open();
        exec("INSERT INTO production_orders (order_id, product_id, quantity, due_date) "
                + "VALUES ('PO1', 'P1', 10, DATE '2017-06-01')");
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery(
                     "SELECT status, priority, confirmed_qty, source FROM production_orders WHERE order_id = 'PO1'")) {
            assertTrue(rs.next());
            assertEquals("OPEN", rs.getString(1));
            assertEquals(5, rs.getInt(2));
            assertEquals(0, rs.getInt(3));
            assertEquals("LOCAL", rs.getString(4));
        }
    }

    @Test
    public void resetOnEmptyDatabaseSucceeds() throws SQLException {
        conn = TestDatabase.openEmpty();
        SchemaLoader.reset(conn);
        for (String table : TABLES) {
            assertTrue("missing table " + table, tableExists(table));
        }
    }

    @Test
    public void resetTwiceOnPopulatedDatabaseLeavesEmptyTables() throws SQLException {
        conn = TestDatabase.open();
        exec("INSERT INTO production_orders (order_id, product_id, quantity, due_date) "
                + "VALUES ('PO1', 'P1', 10, DATE '2017-06-01')");
        exec("INSERT INTO machines (machine_id, machine_type) VALUES ('M1', 'LATHE')");
        exec("INSERT INTO production_schedule (schedule_id, order_id, machine_id, start_time, end_time) "
                + "VALUES (seq_schedule.NEXTVAL, 'PO1', 'M1', SYSTIMESTAMP, SYSTIMESTAMP)");
        exec("INSERT INTO material_inventory (material_id, material_name) VALUES ('MAT1', 'Steel')");
        exec("INSERT INTO inventory_movements (movement_id, material_id, movement_type, quantity) "
                + "VALUES (seq_movement.NEXTVAL, 'MAT1', 'RECEIPT', 5)");
        conn.commit();

        SchemaLoader.reset(conn);
        SchemaLoader.reset(conn);

        for (String table : TABLES) {
            assertEquals("table " + table + " not empty", 0, count(table));
        }
        assertEquals(1L, nextval("seq_schedule"));
    }

    @Test
    public void nonMissingObjectErrorIsStillThrownWhenIgnoringMissing() throws SQLException {
        conn = TestDatabase.openEmpty();
        try {
            SchemaLoader.applyIgnoringMissing(conn, "test_fails_after_missing.sql");
            fail("duplicate column error must propagate");
        } catch (SQLException expected) {
            assertEquals(expected.getMessage(), 42121, expected.getErrorCode());
        }
    }

    @Test
    public void missingObjectErrorIsThrownByApply() throws SQLException {
        conn = TestDatabase.openEmpty();
        try {
            SchemaLoader.apply(conn, "drop.sql");
            fail("plain apply must not ignore missing-object errors");
        } catch (SQLException expected) {
            assertEquals(42102, expected.getErrorCode());
        }
    }

    @Test(expected = SQLException.class)
    public void unknownResourceIsRejected() throws SQLException {
        conn = TestDatabase.openEmpty();
        SchemaLoader.apply(conn, "does_not_exist.sql");
    }

    @Test
    public void splitIgnoresSemicolonsInCommentsAndLiterals() {
        List<String> parts = SchemaLoader.split(
                "-- header; not a statement\n"
                        + "CREATE TABLE a (x VARCHAR2(5) DEFAULT 'a;b');\n"
                        + "/* block; comment */ INSERT INTO a VALUES ('it''s;');\n"
                        + "  \n");
        assertEquals(2, parts.size());
        assertTrue(parts.get(0), parts.get(0).startsWith("CREATE TABLE a"));
        assertTrue(parts.get(0), parts.get(0).endsWith("DEFAULT 'a;b')"));
        assertTrue(parts.get(1), parts.get(1).endsWith("VALUES ('it''s;')"));
    }

    private void exec(String sql) throws SQLException {
        try (Statement st = conn.createStatement()) {
            st.execute(sql);
        }
    }

    private long nextval(String seq) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT " + seq + ".NEXTVAL FROM dual")) {
            assertTrue(rs.next());
            return rs.getLong(1);
        }
    }

    private int count(String table) throws SQLException {
        try (Statement st = conn.createStatement();
             ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM " + table)) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private boolean tableExists(String table) throws SQLException {
        return exists("SELECT 1 FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA = 'PUBLIC' AND TABLE_NAME = ?",
                table);
    }

    private boolean sequenceExists(String seq) throws SQLException {
        return exists("SELECT 1 FROM INFORMATION_SCHEMA.SEQUENCES WHERE SEQUENCE_SCHEMA = 'PUBLIC' AND SEQUENCE_NAME = ?",
                seq);
    }

    private boolean indexExists(String index) throws SQLException {
        return exists("SELECT 1 FROM INFORMATION_SCHEMA.INDEXES WHERE TABLE_SCHEMA = 'PUBLIC' AND INDEX_NAME = ?",
                index);
    }

    private boolean columnExists(String table, String column) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT 1 FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_SCHEMA = 'PUBLIC' "
                        + "AND TABLE_NAME = ? AND COLUMN_NAME = ?")) {
            ps.setString(1, table);
            ps.setString(2, column);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }

    private boolean exists(String sql, String name) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, name);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next();
            }
        }
    }
}
