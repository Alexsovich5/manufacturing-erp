package com.example.erp.schedule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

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
import com.example.erp.model.InventoryMovement;
import com.example.erp.model.Machine;
import com.example.erp.model.Material;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.Routing;
import com.example.erp.model.ScheduleEntry;

public class ProductionSchedulerTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private Connection conn;
    private AppConfig config;

    @Before
    public void setUp() throws SQLException, IOException {
        conn = TestDatabase.open();
        File props = tmp.newFile("application.properties");
        Files.write(props.toPath(), "quality.check.threshold=95\n".getBytes(StandardCharsets.UTF_8));
        config = AppConfig.load(props.toPath(), Collections.<String, String>emptyMap(), new Properties());
        seed();
        conn.commit();
    }

    @After
    public void tearDown() throws SQLException {
        TestDatabase.close(conn);
    }

    private static Date at(String yyyyMmDdHhMm) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm").parse(yyyyMmDdHhMm);
        } catch (ParseException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static ProductionOrder order(String id, String product, int qty, int priority,
            String due, String status) {
        ProductionOrder o = new ProductionOrder();
        o.setOrderId(id);
        o.setProductId(product);
        o.setPlant("1000");
        o.setQuantity(qty);
        o.setPriority(priority);
        o.setDueDate(at(due + " 00:00"));
        o.setStatus(status);
        return o;
    }

    private static Machine machine(String id, String type, String status) {
        Machine m = new Machine();
        m.setMachineId(id);
        m.setType(type);
        m.setCapacityPerHour(40);
        m.setStatus(status);
        return m;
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

    /*
     * CNC-01 is the only operational machine. FG-100 runs on CNC at 1.5 min/unit and needs
     * 2 RM-STEEL + 1 RM-BOLT per unit; FG-200 needs a PRESS (in maintenance); FG-300 has no
     * routing; FG-400 runs on CNC and is declared material-free (bom_required = 'N').
     *
     * PO-A (prio 9, 40 units): steel 80, bolt 40, 60 min -> 00:00-01:00
     * PO-B (prio 5, 40 units): steel 80, bolt 40, 60 min -> 01:00-02:00
     * PO-C (prio 1, 10 units): bolt 10 > 0 left -> INSUFFICIENT_MATERIAL
     * PO-D: NO_MACHINE, PO-E: NO_ROUTING
     * PO-OLD is already SCHEDULED, PO-LATE is due outside the window: neither is loaded.
     */
    private void seed() throws SQLException {
        MachineDao machines = new MachineDao(conn);
        machines.insert(machine("CNC-01", "CNC", "OPERATIONAL"));
        machines.insert(machine("PRESS-01", "PRESS", "MAINTENANCE"));

        RoutingDao routings = new RoutingDao(conn);
        routings.insert(new Routing("FG-100", "CNC", new BigDecimal("1.50")));
        routings.insert(new Routing("FG-200", "PRESS", new BigDecimal("0.50")));
        routings.insert(new Routing("FG-400", "CNC", new BigDecimal("3.00"), false));

        MaterialDao materials = new MaterialDao(conn);
        materials.insert(material("RM-STEEL", 500));
        materials.insert(material("RM-BOLT", 80));

        BomDao bom = new BomDao(conn);
        bom.insert(new BomLine("FG-100", "RM-STEEL", new BigDecimal("2")));
        bom.insert(new BomLine("FG-100", "RM-BOLT", new BigDecimal("1")));

        OrderDao orders = new OrderDao(conn);
        orders.upsert(order("PO-A", "FG-100", 40, 9, "2017-03-05", "OPEN"));
        orders.upsert(order("PO-B", "FG-100", 40, 5, "2017-03-06", "OPEN"));
        orders.upsert(order("PO-C", "FG-100", 10, 1, "2017-03-07", "OPEN"));
        orders.upsert(order("PO-D", "FG-200", 10, 5, "2017-03-08", "OPEN"));
        orders.upsert(order("PO-E", "FG-300", 10, 5, "2017-03-09", "OPEN"));
        orders.upsert(order("PO-OLD", "FG-100", 10, 9, "2017-03-02", "SCHEDULED"));
        orders.upsert(order("PO-LATE", "FG-100", 10, 9, "2017-04-15", "OPEN"));
    }

    private ProductionScheduler scheduler() {
        return new ProductionScheduler(conn, config);
    }

    private ScheduleResult runMarch(ProductionScheduler s) throws SQLException {
        return s.generateSchedule(at("2017-03-01 00:00"), at("2017-03-31 00:00"));
    }

    private int count(String sql) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private String status(String orderId) throws SQLException {
        return new OrderDao(conn).findById(orderId).getStatus();
    }

    private Material stock(String id) throws SQLException {
        return new MaterialDao(conn).find(id);
    }

    @Test
    public void schedulesPlaceableOrdersAndPersistsEverythingInOneCommit() throws SQLException {
        ScheduleResult result = runMarch(scheduler());

        // Nothing is left pending: a rollback after the call must not undo the work.
        conn.rollback();

        List<ScheduleEntry> scheduled = result.getScheduled();
        assertEquals(2, scheduled.size());
        assertEquals("PO-A", scheduled.get(0).getOrderId());
        assertEquals("CNC-01", scheduled.get(0).getMachineId());
        assertEquals(at("2017-03-01 00:00").getTime(), scheduled.get(0).getStartTime().getTime());
        assertEquals(at("2017-03-01 01:00").getTime(), scheduled.get(0).getEndTime().getTime());
        assertEquals("SCHEDULED", scheduled.get(0).getStatus());
        assertEquals("PO-B", scheduled.get(1).getOrderId());
        assertEquals(at("2017-03-01 01:00").getTime(), scheduled.get(1).getStartTime().getTime());
        assertEquals(at("2017-03-01 02:00").getTime(), scheduled.get(1).getEndTime().getTime());

        assertEquals("SCHEDULED", status("PO-A"));
        assertEquals("SCHEDULED", status("PO-B"));

        List<Long> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT schedule_id, order_id, machine_id, start_time, end_time, status "
                + "FROM production_schedule ORDER BY schedule_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                ids.add(rs.getLong(1));
                String orderId = rs.getString(2);
                assertTrue(orderId.equals("PO-A") || orderId.equals("PO-B"));
                assertEquals("CNC-01", rs.getString(3));
                assertEquals("SCHEDULED", rs.getString(6));
            }
        }
        assertEquals(2, ids.size());
        // Sequence-assigned: seq_schedule starts at 1 in a fresh schema.
        assertEquals(1L, ids.get(0).longValue());
        assertEquals(2L, ids.get(1).longValue());

        assertEquals(500, stock("RM-STEEL").getQuantityOnHand());
        assertEquals(160, stock("RM-STEEL").getQuantityReserved());
        assertEquals(80, stock("RM-BOLT").getQuantityOnHand());
        assertEquals(80, stock("RM-BOLT").getQuantityReserved());

        List<InventoryMovement> steel = new MaterialDao(conn).findMovements("RM-STEEL");
        assertEquals(2, steel.size());
        for (InventoryMovement m : steel) {
            assertEquals("RESERVE", m.getMovementType());
            assertEquals(80, m.getQuantity());
        }
        assertEquals(4, count("SELECT COUNT(*) FROM inventory_movements WHERE movement_type = 'RESERVE'"));
        assertEquals(40, new MaterialDao(conn).reservedFor("RM-BOLT", "PO-A"));
        assertEquals(40, new MaterialDao(conn).reservedFor("RM-BOLT", "PO-B"));
    }

    @Test
    public void skippedOrdersStayOpenWithTheirReason() throws SQLException {
        ScheduleResult result = runMarch(scheduler());

        assertEquals(3, result.getSkipped().size());
        assertEquals(SkipReason.INSUFFICIENT_MATERIAL, result.getSkipped().get("PO-C"));
        assertEquals(SkipReason.NO_MACHINE, result.getSkipped().get("PO-D"));
        assertEquals(SkipReason.NO_ROUTING, result.getSkipped().get("PO-E"));

        assertEquals("OPEN", status("PO-C"));
        assertEquals("OPEN", status("PO-D"));
        assertEquals("OPEN", status("PO-E"));
        assertEquals("OPEN", status("PO-LATE"));
        assertEquals(0, count("SELECT COUNT(*) FROM inventory_movements WHERE order_id IN ('PO-C', 'PO-D', 'PO-E')"));
        assertEquals(0, count("SELECT COUNT(*) FROM production_schedule WHERE order_id IN ('PO-C', 'PO-D', 'PO-E', 'PO-OLD', 'PO-LATE')"));
    }

    @Test
    public void failureMidwayRollsBackReservationsAndStatusChanges() throws SQLException {
        // Reads go to the real connection; the insert runs on a closed one, so it fails
        // after the reservations have already been written.
        Connection closed = TestDatabase.openEmpty();
        closed.close();
        final ScheduleDao broken = new ScheduleDao(closed);
        ScheduleDao failingInsert = new ScheduleDao(conn) {
            @Override
            public List<Long> insertBatch(List<ScheduleEntry> entries) throws SQLException {
                assertEquals(160, stock("RM-STEEL").getQuantityReserved());
                return broken.insertBatch(entries);
            }
        };
        ProductionScheduler failing = new ProductionScheduler(conn, config, failingInsert);

        try {
            runMarch(failing);
            fail("expected SQLException from the schedule insert");
        } catch (SQLException expected) {
            assertNotNull(expected.getMessage());
        }

        assertEquals(0, count("SELECT COUNT(*) FROM production_schedule"));
        assertEquals(0, count("SELECT COUNT(*) FROM inventory_movements"));
        assertEquals(0, stock("RM-STEEL").getQuantityReserved());
        assertEquals(0, stock("RM-BOLT").getQuantityReserved());
        assertEquals("OPEN", status("PO-A"));
        assertEquals("OPEN", status("PO-B"));

        // The connection is still usable and a clean run afterwards succeeds.
        assertEquals(2, runMarch(scheduler()).getScheduled().size());
    }

    @Test
    public void rerunDoesNotRescheduleAndQueuesNewWorkAfterExistingRuns() throws SQLException {
        runMarch(scheduler());

        new OrderDao(conn).upsert(order("PO-F", "FG-400", 20, 5, "2017-03-20", "OPEN"));
        conn.commit();

        ScheduleResult second = runMarch(scheduler());

        assertEquals(1, second.getScheduled().size());
        ScheduleEntry f = second.getScheduled().get(0);
        assertEquals("PO-F", f.getOrderId());
        // CNC-01 is busy until 02:00 from the first run; 20 units x 3 min = 60 min.
        assertEquals(at("2017-03-01 02:00").getTime(), f.getStartTime().getTime());
        assertEquals(at("2017-03-01 03:00").getTime(), f.getEndTime().getTime());

        assertEquals(3, count("SELECT COUNT(*) FROM production_schedule"));
        assertEquals(1, count("SELECT COUNT(*) FROM production_schedule WHERE order_id = 'PO-A'"));
        assertEquals(1, count("SELECT COUNT(*) FROM production_schedule WHERE order_id = 'PO-B'"));
        assertEquals(160, stock("RM-STEEL").getQuantityReserved());
        assertEquals(4, count("SELECT COUNT(*) FROM inventory_movements"));
        assertEquals("SCHEDULED", status("PO-F"));
    }
}
