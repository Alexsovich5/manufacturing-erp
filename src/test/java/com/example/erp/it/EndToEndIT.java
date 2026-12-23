package com.example.erp.it;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/**
 * Runs the whole CLI flow against the H2 server container and checks the result from a
 * separate connection: init-db --reset, seed, import-sap, schedule, quality record, kpi.
 */
public class EndToEndIT {

    private static final String FROM = "2017-03-01";
    private static final String TO = "2017-03-31";

    private static DbWait.Result ok(String... args) throws Exception {
        DbWait.Result r = DbWait.cli(args);
        assertEquals("exit code of " + String.join(" ", args) + ": " + r.err, 0, r.code);
        return r;
    }

    private static List<String> column(String sql) throws Exception {
        List<String> values = new ArrayList<String>();
        try (Connection c = DbWait.connect();
                Statement st = c.createStatement();
                ResultSet rs = st.executeQuery(sql)) {
            while (rs.next()) {
                values.add(rs.getString(1));
            }
        }
        return values;
    }

    private static int intValue(String sql) throws Exception {
        List<String> values = column(sql);
        assertEquals("rows for " + sql, 1, values.size());
        return Integer.parseInt(values.get(0));
    }

    @Test
    public void fullFlowSchedulesReservesAndReports() throws Exception {
        try (Connection c = DbWait.connect()) {
            assertTrue(c.isValid(5));
        }
        ok("init-db", "--reset");
        ok("seed");

        DbWait.Result imported = ok("import-sap", "--plant", "1000", "--from", FROM, "--to", TO);
        assertTrue(imported.out, imported.out.contains("Imported 7 orders"));

        DbWait.Result scheduled = ok("schedule", "--from", FROM, "--to", TO);
        assertTrue(scheduled.out, scheduled.out.contains("Scheduled: 2"));
        assertTrue(scheduled.out, scheduled.out.contains("Late: 0"));
        assertTrue(scheduled.out, scheduled.out.contains("000001000106 INSUFFICIENT_MATERIAL"));

        ok("quality", "record", "--order", "000001000102", "--type", "VISUAL", "--result", "PASS",
                "--inspector", "QC-01");

        DbWait.Result kpi = ok("kpi", "--from", FROM, "--to", TO, "--csv");

        // Schedule rows: the two OPEN orders whose material is covered, one row per segment.
        List<String> scheduledOrders = column("SELECT DISTINCT order_id FROM production_schedule ORDER BY order_id");
        assertEquals("[000001000101, 000001000104]", scheduledOrders.toString());
        // FG-100: CNC (setup + run) then PRESS (setup + run); CNC-01 is down, so CNC-02.
        assertEquals("[1 CNC-02 SETUP, 1 CNC-02 RUN, 2 PRESS-01 SETUP, 2 PRESS-01 RUN]",
                column("SELECT step_no || ' ' || machine_id || ' ' || segment_type FROM production_schedule "
                + "WHERE order_id = '000001000101' ORDER BY start_time").toString());
        // FG-200: setup, then a run split at the 14:00 press shift end.
        assertEquals("[PRESS-01 SETUP, PRESS-01 RUN, PRESS-01 RUN]",
                column("SELECT machine_id || ' ' || segment_type FROM production_schedule "
                + "WHERE order_id = '000001000104' ORDER BY start_time").toString());
        assertEquals(2, intValue("SELECT COUNT(*) FROM production_orders WHERE status = 'SCHEDULED'"));
        assertEquals("[OPEN]", column("SELECT status FROM production_orders WHERE order_id = '000001000106'")
                .toString());

        // Reservations from the bills of materials: 500 x FG-100, 150 x FG-200.
        assertEquals(1000, intValue("SELECT quantity_reserved FROM material_inventory WHERE material_id = 'RM-STEEL'"));
        assertEquals(225, intValue("SELECT quantity_reserved FROM material_inventory WHERE material_id = 'RM-ALU'"));
        assertEquals(600, intValue("SELECT quantity_reserved FROM material_inventory WHERE material_id = 'RM-BOLT'"));
        assertEquals(0, intValue("SELECT quantity_reserved FROM material_inventory WHERE material_id = 'RM-PAINT'"));
        assertEquals(3, intValue("SELECT COUNT(*) FROM inventory_movements WHERE movement_type = 'RESERVE'"));
        assertEquals(1000, intValue("SELECT SUM(quantity) FROM inventory_movements "
                + "WHERE movement_type = 'RESERVE' AND order_id = '000001000101'"));

        assertEquals(1, intValue("SELECT COUNT(*) FROM quality_checks WHERE order_id = '000001000102'"));

        // KPI output reflects the committed state.
        String csv = kpi.out;
        assertEquals("section,key,value", csv.split("\n")[0].trim());
        assertTrue(csv, csv.contains("orders,SCHEDULED,2"));
        assertTrue(csv, csv.contains("orders,TOTAL,7"));
        // Working time only: PRESS-01 20 + 100 + 25 + 55 + 65 min, CNC-02 30 + 250 min.
        assertTrue(csv, csv.contains("machine_hours,PRESS-01,4.42"));
        assertTrue(csv, csv.contains("machine_hours,CNC-02,4.67"));
        assertTrue(csv, csv.contains("below_reorder,RM-PAINT,80"));
        assertTrue(csv, csv.contains("quality,overall_pass_rate,100"));
        assertTrue(csv, csv.contains("quality,orders_inspected,1"));
        assertTrue(csv, csv.contains("quality,non_compliant_orders,0"));
        // 000001000105 is COMPLETED in SAP but has no inspection.
        assertTrue(csv, csv.contains("quality,completed_without_checks,1"));
    }
}
