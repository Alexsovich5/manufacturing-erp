package com.example.erp.report;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.example.erp.db.MachineDao;
import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.ScheduleDao;
import com.example.erp.db.TestDatabase;
import com.example.erp.model.Machine;
import com.example.erp.model.Material;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.QualityCheck;
import com.example.erp.model.ScheduleEntry;
import com.example.erp.quality.QualityControl;

public class KpiServiceTest {

    private static final BigDecimal THRESHOLD = new BigDecimal("95");

    private Connection conn;
    private KpiService service;
    private Date from;
    private Date to;

    @Before
    public void setUp() throws Exception {
        conn = TestDatabase.open();
        service = new KpiService(conn, THRESHOLD);
        from = time("2017-03-06 00:00");
        to = time("2017-03-08 00:00");
    }

    @After
    public void tearDown() throws SQLException {
        TestDatabase.close(conn);
    }

    private static Date time(String s) throws ParseException {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm").parse(s);
    }

    private void order(String id, String status) throws SQLException {
        ProductionOrder o = new ProductionOrder();
        o.setOrderId(id);
        o.setProductId("FG-100");
        o.setPlant("1000");
        o.setQuantity(10);
        o.setStatus(status);
        o.setDueDate(new Date(0L));
        new OrderDao(conn).upsert(o);
    }

    private void machine(String id) throws SQLException {
        Machine m = new Machine();
        m.setMachineId(id);
        m.setType("CNC");
        m.setCapacityPerHour(10);
        m.setStatus("OPERATIONAL");
        new MachineDao(conn).insert(m);
    }

    private void schedule(String orderId, String machineId, String start, String end) throws Exception {
        ScheduleEntry e = new ScheduleEntry();
        e.setOrderId(orderId);
        e.setMachineId(machineId);
        e.setStartTime(time(start));
        e.setEndTime(time(end));
        e.setStatus("SCHEDULED");
        new ScheduleDao(conn).insertBatch(Arrays.asList(e));
    }

    private void material(String id, int onHand, int reserved, int reorder) throws SQLException {
        Material m = new Material();
        m.setMaterialId(id);
        m.setMaterialName("Material " + id);
        m.setQuantityOnHand(onHand);
        m.setQuantityReserved(reserved);
        m.setReorderLevel(reorder);
        m.setUnitOfMeasure("PC");
        m.setWarehouseLocation("A-01");
        new MaterialDao(conn).insert(m);
    }

    private void checks(String orderId, int passes, int fails) throws SQLException {
        QualityControl qc = new QualityControl(conn, THRESHOLD);
        for (int i = 0; i < passes + fails; i++) {
            QualityCheck c = new QualityCheck();
            c.setOrderId(orderId);
            c.setInspectorId("QA-1");
            c.setCheckType("VISUAL");
            c.setResult(i < passes ? QualityCheck.PASS : QualityCheck.FAIL);
            c.setDefectsFound(i < passes ? 0 : 1);
            qc.record(c);
        }
    }

    private int rows(String table) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM " + table);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private void seedAll() throws Exception {
        order("PO-1", "OPEN");
        order("PO-2", "OPEN");
        order("PO-3", "SCHEDULED");
        order("PO-4", "COMPLETED");
        machine("CNC-01");
        machine("CNC-02");
        schedule("PO-3", "CNC-01", "2017-03-06 08:00", "2017-03-06 12:30");
        // Starts before the window: only 2017-03-06 00:00 to 02:00 counts.
        schedule("PO-3", "CNC-02", "2017-03-05 22:00", "2017-03-06 02:00");
        // Ends after the window: only 2017-03-07 23:00 to 2017-03-08 00:00 counts.
        schedule("PO-4", "CNC-02", "2017-03-07 23:00", "2017-03-08 05:00");
        // Entirely outside the window.
        schedule("PO-4", "CNC-01", "2017-03-09 08:00", "2017-03-09 10:00");
        material("RM-1", 50, 0, 100);   // below
        material("RM-2", 500, 0, 100);  // fine
        material("RM-3", 150, 50, 100); // available 100, at reorder level
        checks("PO-3", 3, 1); // 75.00, non-compliant
        checks("PO-4", 1, 0); // 100.00
        conn.commit();
    }

    @Test
    public void countsOrdersByStatus() throws Exception {
        seedAll();
        KpiSnapshot s = service.snapshot(from, to);
        Map<String, Integer> byStatus = s.getOrdersByStatus();
        assertEquals(3, byStatus.size());
        assertEquals(Integer.valueOf(1), byStatus.get("COMPLETED"));
        assertEquals(Integer.valueOf(2), byStatus.get("OPEN"));
        assertEquals(Integer.valueOf(1), byStatus.get("SCHEDULED"));
        assertEquals(4, s.getTotalOrders());
    }

    @Test
    public void sumsScheduledHoursPerMachineClippedToTheWindow() throws Exception {
        seedAll();
        Map<String, BigDecimal> hours = service.snapshot(from, to).getMachineHours();
        assertEquals(2, hours.size());
        assertEquals(new BigDecimal("4.50"), hours.get("CNC-01"));
        assertEquals(new BigDecimal("3.00"), hours.get("CNC-02"));
    }

    @Test
    public void listsMaterialsAtOrBelowReorderLevel() throws Exception {
        seedAll();
        List<Material> below = service.snapshot(from, to).getBelowReorder();
        assertEquals(2, below.size());
        assertEquals("RM-1", below.get(0).getMaterialId());
        assertEquals("RM-3", below.get(1).getMaterialId());
    }

    @Test
    public void reportsOverallPassRateAndNonCompliantOrders() throws Exception {
        seedAll();
        KpiSnapshot s = service.snapshot(from, to);
        // 4 of 5 checks passed.
        assertEquals(new BigDecimal("80.00"), s.getOverallPassRate());
        assertEquals(2, s.getOrdersInspected());
        assertEquals(1, s.getNonCompliantOrders());
        assertEquals(0, THRESHOLD.compareTo(s.getThreshold()));
    }

    @Test
    public void completedOrderWithoutChecksIsCountedNotTreatedAsCompliant() throws Exception {
        seedAll();
        order("PO-5", "COMPLETED");
        conn.commit();

        KpiSnapshot s = service.snapshot(from, to);

        assertEquals(1, s.getCompletedWithoutChecks());
        assertEquals(1, s.getNonCompliantOrders());
        assertTrue(s.toText(), s.toText().contains("Completed orders without checks: 1"));
        assertTrue(s.toCsv(), s.toCsv().contains("quality,completed_without_checks,1\n"));
    }

    @Test
    public void onlyReadsTheDatabase() throws Exception {
        seedAll();
        service.snapshot(from, to);
        conn.rollback();
        assertEquals(4, rows("production_orders"));
        assertEquals(4, rows("production_schedule"));
        assertEquals(0, rows("inventory_movements"));
        assertEquals(5, rows("quality_checks"));
    }

    @Test
    public void emptyDatabaseRendersZerosAndNoPassRate() throws Exception {
        KpiSnapshot s = service.snapshot(from, to);
        assertEquals(0, s.getTotalOrders());
        assertTrue(s.getOrdersByStatus().isEmpty());
        assertTrue(s.getMachineHours().isEmpty());
        assertTrue(s.getBelowReorder().isEmpty());
        assertNull(s.getOverallPassRate());
        assertEquals(0, s.getOrdersInspected());
        assertEquals(0, s.getNonCompliantOrders());
        assertEquals(0, s.getCompletedWithoutChecks());

        String text = s.toText();
        assertTrue(text, text.contains("Total orders: 0"));
        assertTrue(text, text.contains("Overall pass rate: n/a (no checks recorded)"));
        assertTrue(text, text.contains("Non-compliant orders: 0"));
        assertTrue(text, text.contains("Completed orders without checks: 0"));
        assertFalse(text, text.contains("null"));
        assertFalse(text, text.contains("0.00"));

        String[] csv = s.toCsv().split("\n", -1);
        assertEquals(KpiSnapshot.CSV_HEADER, csv[0]);
        assertEquals(Arrays.asList(
                KpiSnapshot.CSV_HEADER,
                "orders,TOTAL,0",
                "quality,overall_pass_rate,",
                "quality,orders_inspected,0",
                "quality,non_compliant_orders,0",
                "quality,completed_without_checks,0",
                ""), Arrays.asList(csv));
    }

    @Test
    public void textListsEverySection() throws Exception {
        seedAll();
        String text = service.snapshot(from, to).toText();
        assertTrue(text, text.startsWith("KPI Summary\n"));
        assertTrue(text, text.contains("Window: 2017-03-06 00:00 to 2017-03-08 00:00"));
        assertTrue(text, text.contains("  OPEN") && text.contains("Total orders: 4"));
        assertTrue(text, text.contains("  CNC-01") && text.contains("4.50"));
        assertTrue(text, text.contains("  RM-1") && text.contains("available 50, reorder level 100"));
        assertTrue(text, text.contains("Overall pass rate: 80.00 %"));
        assertTrue(text, text.contains("Non-compliant orders: 1 (threshold 95 %)"));
    }

    @Test
    public void csvHasAFixedHeaderAndOneRowPerValue() throws Exception {
        seedAll();
        String csv = service.snapshot(from, to).toCsv();
        assertEquals("section,key,value", KpiSnapshot.CSV_HEADER);
        assertEquals(Arrays.asList(
                "section,key,value",
                "orders,COMPLETED,1",
                "orders,OPEN,2",
                "orders,SCHEDULED,1",
                "orders,TOTAL,4",
                "machine_hours,CNC-01,4.50",
                "machine_hours,CNC-02,3.00",
                "below_reorder,RM-1,50",
                "below_reorder,RM-3,100",
                "quality,overall_pass_rate,80.00",
                "quality,orders_inspected,2",
                "quality,non_compliant_orders,1",
                "quality,completed_without_checks,0"), Arrays.asList(csv.split("\n")));
    }

    @Test
    public void csvQuotesKeysContainingCommasOrQuotes() {
        assertEquals("plain", KpiSnapshot.csvField("plain"));
        assertEquals("\"a,b\"", KpiSnapshot.csvField("a,b"));
        assertEquals("\"say \"\"hi\"\"\"", KpiSnapshot.csvField("say \"hi\""));
    }

    @Test(expected = IllegalArgumentException.class)
    public void windowMustNotEndBeforeItStarts() throws Exception {
        service.snapshot(to, from);
    }
}
