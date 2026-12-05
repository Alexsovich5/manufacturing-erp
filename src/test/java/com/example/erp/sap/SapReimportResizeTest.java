package com.example.erp.sap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Properties;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import com.example.erp.config.AppConfig;
import com.example.erp.db.BomDao;
import com.example.erp.db.MachineDao;
import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.RoutingDao;
import com.example.erp.db.ScheduleDao;
import com.example.erp.db.TestDatabase;
import com.example.erp.model.BomLine;
import com.example.erp.model.Machine;
import com.example.erp.model.Material;
import com.example.erp.model.Routing;
import com.example.erp.model.ScheduleEntry;
import com.example.erp.schedule.ProductionScheduler;
import com.example.erp.schedule.ScheduleResult;
import com.example.erp.schedule.SkipReason;

/**
 * An SAP re-import that changes the quantity or material of an order that is already
 * SCHEDULED must leave its schedule row and reservations matching the new values.
 *
 * <p>Master data: CNC-01 is the only machine. FG-100 runs on CNC at 1.5 min/unit and
 * needs 2 RM-STEEL + 1 RM-BOLT per unit (500 steel, 200 bolts on hand). FG-500 has a CNC
 * routing but no bill of materials.
 */
public class SapReimportResizeTest {

    private static final String PO_A = "000001000001";
    private static final String PO_B = "000001000002";

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Connection conn;
    private AppConfig config;
    private ListSource source;
    private SapOrderImporter importer;

    @Before
    public void setUp() throws SQLException, IOException {
        conn = TestDatabase.open();
        File props = tmp.newFile("application.properties");
        Files.write(props.toPath(), "quality.check.threshold=95\n".getBytes(StandardCharsets.UTF_8));
        config = AppConfig.load(props.toPath(), Collections.<String, String>emptyMap(), new Properties());

        Machine cnc = new Machine();
        cnc.setMachineId("CNC-01");
        cnc.setType("CNC");
        cnc.setCapacityPerHour(40);
        cnc.setStatus("OPERATIONAL");
        new MachineDao(conn).insert(cnc);
        new RoutingDao(conn).insert(new Routing("FG-100", "CNC", new BigDecimal("1.50")));
        new RoutingDao(conn).insert(new Routing("FG-500", "CNC", new BigDecimal("1.00")));
        new MaterialDao(conn).insert(material("RM-STEEL", 500));
        new MaterialDao(conn).insert(material("RM-BOLT", 200));
        new BomDao(conn).insert(new BomLine("FG-100", "RM-STEEL", new BigDecimal("2")));
        new BomDao(conn).insert(new BomLine("FG-100", "RM-BOLT", new BigDecimal("1")));
        conn.commit();

        source = new ListSource();
        importer = new SapOrderImporter(conn, source);
    }

    @After
    public void tearDown() throws SQLException {
        TestDatabase.close(conn);
    }

    /** A source whose orders a test can change between imports. */
    private static class ListSource implements SapOrderSource {
        final List<SapProductionOrder> orders = new ArrayList<>();

        @Override
        public List<SapProductionOrder> fetchOrders(String plant, Date from, Date to) {
            return new ArrayList<>(orders);
        }

        void set(SapProductionOrder... replacement) {
            orders.clear();
            Collections.addAll(orders, replacement);
        }
    }

    private static Material material(String id, int onHand) {
        Material m = new Material();
        m.setMaterialId(id);
        m.setMaterialName(id + " name");
        m.setQuantityOnHand(onHand);
        m.setQuantityReserved(0);
        m.setReorderLevel(10);
        m.setUnitOfMeasure("EA");
        m.setWarehouseLocation("WH-1");
        return m;
    }

    private static Date at(String yyyyMmDdHhMm) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm").parse(yyyyMmDdHhMm);
        } catch (ParseException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static SapProductionOrder sap(String aufnr, String material, int qty, String finish) {
        SapProductionOrder o = new SapProductionOrder();
        o.setOrderNumber(aufnr);
        o.setPlant("1000");
        o.setOrderType("PP01");
        o.setSystemStatus("REL");
        o.setMaterial(material);
        o.setOrderQuantity(qty);
        o.setConfirmedYield(0);
        o.setScheduledStart(at("2017-03-01 00:00"));
        o.setScheduledFinish(at(finish + " 00:00"));
        return o;
    }

    private void importAll() throws SQLException {
        importer.importOrders("1000", at("2017-03-01 00:00"), at("2017-03-31 00:00"));
    }

    private ScheduleResult schedule() throws SQLException {
        return new ProductionScheduler(conn, config).generateSchedule(at("2017-03-01 00:00"), at("2017-03-31 00:00"));
    }

    /** Imports and schedules PO_A (40 units, 00:00-01:00: 80 steel, 40 bolts). */
    private void scheduleA() throws SQLException {
        source.set(sap(PO_A, "FG-100", 40, "2017-03-05"));
        importAll();
        assertEquals(1, schedule().getScheduled().size());
    }

    private ScheduleEntry slot(String orderId) throws SQLException {
        List<ScheduleEntry> entries = new ScheduleDao(conn).findByOrder(orderId);
        assertEquals(1, entries.size());
        return entries.get(0);
    }

    private int reserved(String material) throws SQLException {
        return new MaterialDao(conn).find(material).getQuantityReserved();
    }

    private int heldBy(String material, String orderId) throws SQLException {
        return new MaterialDao(conn).reservedFor(material, orderId);
    }

    private String status(String orderId) throws SQLException {
        return new OrderDao(conn).findById(orderId).getStatus();
    }

    private int count(String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    @Test
    public void smallerQuantityShortensSlotAndReleasesSurplus() throws SQLException {
        scheduleA();

        source.set(sap(PO_A, "FG-100", 20, "2017-03-05"));
        importAll();

        assertEquals(Collections.singletonList(PO_A), importer.getResized());
        assertTrue(importer.getUnscheduled().isEmpty());
        assertEquals("SCHEDULED", status(PO_A));
        assertEquals(20, new OrderDao(conn).findById(PO_A).getQuantity());
        assertEquals(at("2017-03-01 00:00"), slot(PO_A).getStartTime());
        assertEquals(at("2017-03-01 00:30"), slot(PO_A).getEndTime());
        assertEquals(40, reserved("RM-STEEL"));
        assertEquals(20, reserved("RM-BOLT"));
        assertEquals(40, heldBy("RM-STEEL", PO_A));
        assertEquals(20, heldBy("RM-BOLT", PO_A));
        assertEquals(2, count("SELECT COUNT(*) FROM inventory_movements WHERE movement_type = 'RELEASE' "
                + "AND order_id = '" + PO_A + "'"));
        assertEquals(500, new MaterialDao(conn).find("RM-STEEL").getQuantityOnHand());

        // The next schedule run does not book or reserve the order again.
        assertEquals(0, schedule().getScheduled().size());
        assertEquals(1, count("SELECT COUNT(*) FROM production_schedule"));
        assertEquals(40, reserved("RM-STEEL"));
    }

    @Test
    public void largerQuantityExtendsLastSlotOnMachineAndReservesMore() throws SQLException {
        scheduleA();

        source.set(sap(PO_A, "FG-100", 100, "2017-03-05"));
        importAll();

        assertEquals(Collections.singletonList(PO_A), importer.getResized());
        assertEquals("SCHEDULED", status(PO_A));
        assertEquals(at("2017-03-01 00:00"), slot(PO_A).getStartTime());
        assertEquals(at("2017-03-01 02:30"), slot(PO_A).getEndTime());
        assertEquals(200, reserved("RM-STEEL"));
        assertEquals(100, reserved("RM-BOLT"));
        assertEquals(200, heldBy("RM-STEEL", PO_A));
        assertEquals(100, heldBy("RM-BOLT", PO_A));
    }

    @Test
    public void largerQuantityThatWouldOverlapNextRunIsUnscheduledAndReplannedAfterIt() throws SQLException {
        source.set(sap(PO_A, "FG-100", 40, "2017-03-05"), sap(PO_B, "FG-100", 40, "2017-03-06"));
        importAll();
        assertEquals(2, schedule().getScheduled().size());
        assertEquals(at("2017-03-01 01:00"), slot(PO_B).getStartTime());

        source.set(sap(PO_A, "FG-100", 60, "2017-03-05"), sap(PO_B, "FG-100", 40, "2017-03-06"));
        importAll();

        assertEquals(Collections.singletonList(PO_A), importer.getUnscheduled());
        assertTrue(importer.getResized().isEmpty());
        assertEquals("OPEN", status(PO_A));
        assertEquals(0, count("SELECT COUNT(*) FROM production_schedule WHERE order_id = '" + PO_A + "'"));
        assertEquals(0, heldBy("RM-STEEL", PO_A));
        assertEquals(0, heldBy("RM-BOLT", PO_A));
        // PO_B is untouched.
        assertEquals("SCHEDULED", status(PO_B));
        assertEquals(at("2017-03-01 01:00"), slot(PO_B).getStartTime());
        assertEquals(80, reserved("RM-STEEL"));
        assertEquals(40, reserved("RM-BOLT"));

        ScheduleResult again = schedule();

        assertEquals(1, again.getScheduled().size());
        assertEquals(PO_A, again.getScheduled().get(0).getOrderId());
        // Queued behind PO_B (ends 02:00): 60 units x 1.5 min = 90 min.
        assertEquals(at("2017-03-01 02:00"), slot(PO_A).getStartTime());
        assertEquals(at("2017-03-01 03:30"), slot(PO_A).getEndTime());
        assertEquals(120, heldBy("RM-STEEL", PO_A));
        assertEquals(200, reserved("RM-STEEL"));
        assertEquals(100, reserved("RM-BOLT"));
    }

    @Test
    public void largerQuantityBeyondStockIsUnscheduledAndThenSkipped() throws SQLException {
        scheduleA();

        // 300 units need 600 steel; only 500 on hand.
        source.set(sap(PO_A, "FG-100", 300, "2017-03-05"));
        importAll();

        assertEquals(Collections.singletonList(PO_A), importer.getUnscheduled());
        assertEquals("OPEN", status(PO_A));
        assertEquals(0, reserved("RM-STEEL"));
        assertEquals(0, reserved("RM-BOLT"));
        assertEquals(0, count("SELECT COUNT(*) FROM production_schedule"));

        ScheduleResult again = schedule();

        assertEquals(SkipReason.INSUFFICIENT_MATERIAL, again.getSkipped().get(PO_A));
        assertEquals(0, reserved("RM-STEEL"));
    }

    @Test
    public void materialChangedToProductWithoutBomIsUnscheduledAndThenSkippedWithNoBom() throws SQLException {
        scheduleA();

        source.set(sap(PO_A, "FG-500", 40, "2017-03-05"));
        importAll();

        assertEquals(Collections.singletonList(PO_A), importer.getUnscheduled());
        assertEquals("OPEN", status(PO_A));
        assertEquals(0, reserved("RM-STEEL"));
        assertEquals(0, reserved("RM-BOLT"));

        assertEquals(SkipReason.NO_BOM, schedule().getSkipped().get(PO_A));
        assertEquals(0, count("SELECT COUNT(*) FROM production_schedule"));
    }

    @Test
    public void unchangedQuantityTouchesNeitherSlotNorReservations() throws SQLException {
        scheduleA();
        int movements = count("SELECT COUNT(*) FROM inventory_movements");

        importAll();

        assertTrue(importer.getResized().isEmpty());
        assertTrue(importer.getUnscheduled().isEmpty());
        assertEquals(at("2017-03-01 01:00"), slot(PO_A).getEndTime());
        assertEquals(movements, count("SELECT COUNT(*) FROM inventory_movements"));
    }

    @Test
    public void quantityChangeOnOpenOrderOnlyUpdatesTheOrder() throws SQLException {
        source.set(sap(PO_A, "FG-100", 40, "2017-03-05"));
        importAll();

        source.set(sap(PO_A, "FG-100", 70, "2017-03-05"));
        importAll();

        assertTrue(importer.getResized().isEmpty());
        assertTrue(importer.getUnscheduled().isEmpty());
        assertEquals(70, new OrderDao(conn).findById(PO_A).getQuantity());
        assertEquals(0, count("SELECT COUNT(*) FROM inventory_movements"));
    }

    @Test
    public void resizeRunsInCallersTransaction() throws SQLException {
        scheduleA();

        source.set(sap(PO_A, "FG-100", 20, "2017-03-05"));
        importAll();
        assertEquals(40, reserved("RM-STEEL"));
        conn.rollback();

        assertEquals(40, new OrderDao(conn).findById(PO_A).getQuantity());
        assertEquals(at("2017-03-01 01:00"), slot(PO_A).getEndTime());
        assertEquals(80, reserved("RM-STEEL"));
    }
}
