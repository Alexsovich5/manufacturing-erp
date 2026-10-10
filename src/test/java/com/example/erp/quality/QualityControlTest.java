package com.example.erp.quality;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.math.BigDecimal;
import java.nio.file.Paths;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Collections;
import java.util.Date;
import java.util.Properties;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.example.erp.config.AppConfig;
import com.example.erp.db.OrderDao;
import com.example.erp.db.TestDatabase;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.QualityCheck;

public class QualityControlTest {

    private Connection conn;
    private QualityControl qc;

    @Before
    public void setUp() throws SQLException {
        conn = TestDatabase.open();
        OrderDao orders = new OrderDao(conn);
        for (String id : new String[] {"PO-A", "PO-B", "PO-C", "PO-D"}) {
            ProductionOrder o = new ProductionOrder();
            o.setOrderId(id);
            o.setProductId("FG-100");
            o.setPlant("1000");
            o.setQuantity(10);
            o.setPriority(5);
            o.setStatus("OPEN");
            o.setDueDate(new Date(0L));
            orders.upsert(o);
        }
        conn.commit();
        qc = new QualityControl(conn, new BigDecimal("95"));
    }

    @After
    public void tearDown() throws SQLException {
        TestDatabase.close(conn);
    }

    private static QualityCheck check(String orderId, String result, int defects) {
        QualityCheck c = new QualityCheck();
        c.setOrderId(orderId);
        c.setInspectorId("QA-1");
        c.setCheckType("VISUAL");
        c.setResult(result);
        c.setDefectsFound(defects);
        return c;
    }

    private void record(String orderId, int passes, int fails) throws SQLException {
        for (int i = 0; i < passes; i++) {
            qc.record(check(orderId, QualityCheck.PASS, 0));
        }
        for (int i = 0; i < fails; i++) {
            qc.record(check(orderId, QualityCheck.FAIL, 1));
        }
    }

    private int checkRows() throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM quality_checks");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private void expectRejected(QualityCheck c) throws SQLException {
        try {
            qc.record(c);
            fail("expected IllegalArgumentException");
        } catch (IllegalArgumentException expected) {
            // expected
        }
        assertEquals(0, checkRows());
    }

    private static void assertDecimal(String expected, BigDecimal actual) {
        assertEquals(new BigDecimal(expected), actual);
    }

    // ---- record ----

    @Test
    public void recordStoresTheCheckAndReturnsItsId() throws SQLException {
        long id = qc.record(check("PO-A", "PASS", 0));
        assertTrue(id > 0);
        assertEquals(1, checkRows());
    }

    @Test
    public void recordRejectsResultOtherThanPassOrFail() throws SQLException {
        expectRejected(check("PO-A", "MAYBE", 0));
        expectRejected(check("PO-A", "pass", 0));
        expectRejected(check("PO-A", null, 0));
    }

    @Test
    public void recordRejectsNegativeDefects() throws SQLException {
        expectRejected(check("PO-A", "FAIL", -1));
    }

    @Test
    public void recordRejectsUnknownOrder() throws SQLException {
        expectRejected(check("PO-NOPE", "PASS", 0));
        expectRejected(check(null, "PASS", 0));
    }

    @Test
    public void recordLeavesTheTransactionToTheCaller() throws SQLException {
        qc.record(check("PO-A", "PASS", 0));
        conn.rollback();
        assertEquals(0, checkRows());
    }

    // ---- pass rates ----

    @Test
    public void passRateIsPercentOfPassingChecksWithTwoDecimals() throws SQLException {
        record("PO-A", 3, 1);
        assertDecimal("75.00", qc.passRate("PO-A"));

        record("PO-B", 2, 1);
        assertDecimal("66.67", qc.passRate("PO-B"));
    }

    @Test
    public void passRateIsNullWhenAnOrderHasNoChecks() throws SQLException {
        assertNull(qc.passRate("PO-C"));
    }

    @Test
    public void overallPassRatePoolsAllChecksAcrossOrders() throws SQLException {
        assertNull(qc.overallPassRate());
        record("PO-A", 3, 1);
        record("PO-B", 1, 0);
        // 4 of 5 checks passed; an average of the per-order rates would give 87.50.
        assertDecimal("80.00", qc.overallPassRate());
    }

    // ---- compliance ----

    @Test
    public void complianceReportListsOrdersBelowTheConfiguredThreshold() throws SQLException {
        AppConfig cfg = AppConfig.load(Paths.get("config/application.properties"),
                Collections.<String, String>emptyMap(), new Properties());
        BigDecimal threshold = cfg.getDecimal("quality.check.threshold");
        assertEquals(0, new BigDecimal("95").compareTo(threshold));
        QualityControl configured = new QualityControl(conn, threshold);

        record("PO-A", 3, 1);   // 75.00, below
        record("PO-B", 19, 1);  // 95.00, exactly at threshold: compliant
        record("PO-D", 10, 0);  // 100.00
        // PO-C has no checks and is neither compliant nor non-compliant.

        ComplianceReport report = configured.complianceReport();

        assertEquals(0, new BigDecimal("95").compareTo(report.getThreshold()));
        assertEquals(3, report.getOrdersChecked());
        assertEquals(1, report.getNonCompliant().size());
        ComplianceReport.OrderQuality a = report.getNonCompliant().get(0);
        assertEquals("PO-A", a.getOrderId());
        assertEquals(3, a.getPassed());
        assertEquals(1, a.getFailed());
        assertDecimal("75.00", a.getPassRate());
        // 32 of 34 checks passed.
        assertDecimal("94.12", report.getOverallPassRate());
        assertTrue(!report.isCompliant());
    }

    @Test
    public void complianceReportListsEveryOrderUnderThresholdInIdOrder() throws SQLException {
        record("PO-D", 1, 1);
        record("PO-A", 0, 2);
        record("PO-B", 5, 0);

        ComplianceReport report = qc.complianceReport();

        assertEquals(2, report.getNonCompliant().size());
        assertEquals("PO-A", report.getNonCompliant().get(0).getOrderId());
        assertDecimal("0.00", report.getNonCompliant().get(0).getPassRate());
        assertEquals("PO-D", report.getNonCompliant().get(1).getOrderId());
        assertDecimal("50.00", report.getNonCompliant().get(1).getPassRate());
    }

    @Test
    public void complianceReportWithNoChecksIsEmptyAndCompliant() throws SQLException {
        ComplianceReport report = qc.complianceReport();
        assertEquals(0, report.getOrdersChecked());
        assertTrue(report.getNonCompliant().isEmpty());
        assertNull(report.getOverallPassRate());
        assertTrue(report.getCompletedWithoutChecks().isEmpty());
        assertTrue(report.isCompliant());
    }

    @Test
    public void completedOrderWithoutChecksMakesReportNonCompliant() throws SQLException {
        OrderDao orders = new OrderDao(conn);
        orders.updateStatus("PO-B", "COMPLETED");
        orders.updateStatus("PO-C", "COMPLETED");
        orders.updateStatus("PO-D", "IN_PROGRESS");
        record("PO-C", 5, 0);

        ComplianceReport report = qc.complianceReport();

        assertTrue(report.getNonCompliant().isEmpty());
        assertEquals(Collections.singletonList("PO-B"), report.getCompletedWithoutChecks());
        assertTrue(!report.isCompliant());
    }

    @Test(expected = IllegalArgumentException.class)
    public void thresholdMustNotBeNull() {
        new QualityControl(conn, null);
    }
}
