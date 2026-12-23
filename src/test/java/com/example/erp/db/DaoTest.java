package com.example.erp.db;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Map;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.example.erp.model.BomLine;
import com.example.erp.model.Downtime;
import com.example.erp.model.InventoryMovement;
import com.example.erp.model.Machine;
import com.example.erp.model.Material;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.QualityCheck;
import com.example.erp.model.Routing;
import com.example.erp.model.ScheduleEntry;
import com.example.erp.model.ShiftWindow;

public class DaoTest {

    private Connection conn;

    @Before
    public void setUp() throws SQLException {
        conn = TestDatabase.open();
    }

    @After
    public void tearDown() throws SQLException {
        TestDatabase.close(conn);
    }

    private static Date day(String yyyyMmDd) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd").parse(yyyyMmDd);
        } catch (ParseException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static ProductionOrder order(String id, String status, String due, int priority) {
        ProductionOrder o = new ProductionOrder();
        o.setOrderId(id);
        o.setProductId("FG-100");
        o.setPlant("1000");
        o.setQuantity(50);
        o.setPriority(priority);
        o.setStatus(status);
        o.setDueDate(day(due));
        return o;
    }

    private int countRows(String sql, String param) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            if (param != null) {
                ps.setString(1, param);
            }
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    private static List<String> ids(List<ProductionOrder> orders) {
        List<String> ids = new ArrayList<>();
        for (ProductionOrder o : orders) {
            ids.add(o.getOrderId());
        }
        return ids;
    }

    // ---- OrderDao ----

    @Test
    public void upsertOfNewOrderInsertsOneRowThatRoundTrips() throws SQLException {
        OrderDao dao = new OrderDao(conn);
        ProductionOrder o = order("PO-1", "OPEN", "2017-03-10", 7);
        o.setConfirmedQty(3);
        o.setSource("SAP");
        dao.upsert(o);

        assertEquals(1, countRows("SELECT COUNT(*) FROM production_orders", null));
        ProductionOrder found = dao.findById("PO-1");
        assertNotNull(found);
        assertEquals("FG-100", found.getProductId());
        assertEquals("1000", found.getPlant());
        assertEquals(50, found.getQuantity());
        assertEquals(3, found.getConfirmedQty());
        assertEquals(7, found.getPriority());
        assertEquals("OPEN", found.getStatus());
        assertEquals("SAP", found.getSource());
        assertEquals(day("2017-03-10").getTime(), found.getDueDate().getTime());
    }

    @Test
    public void findByIdReturnsNullForUnknownOrder() throws SQLException {
        assertNull(new OrderDao(conn).findById("NOPE"));
    }

    @Test
    public void upsertOfExistingOrderUpdatesInPlace() throws SQLException {
        OrderDao dao = new OrderDao(conn);
        dao.upsert(order("PO-1", "OPEN", "2017-03-10", 5));

        ProductionOrder changed = order("PO-1", "IN_PROGRESS", "2017-03-12", 5);
        changed.setQuantity(80);
        changed.setConfirmedQty(20);
        dao.upsert(changed);

        assertEquals(1, countRows("SELECT COUNT(*) FROM production_orders", null));
        ProductionOrder found = dao.findById("PO-1");
        assertEquals(80, found.getQuantity());
        assertEquals(20, found.getConfirmedQty());
        assertEquals("IN_PROGRESS", found.getStatus());
        assertEquals(day("2017-03-12").getTime(), found.getDueDate().getTime());
    }

    @Test
    public void upsertLeavesTransactionUncommitted() throws SQLException {
        new OrderDao(conn).upsert(order("PO-1", "OPEN", "2017-03-10", 5));
        assertEquals(1, countRows("SELECT COUNT(*) FROM production_orders", null));
        conn.rollback();
        assertEquals(0, countRows("SELECT COUNT(*) FROM production_orders", null));
    }

    @Test
    public void findOpenDueBetweenExcludesNonOpenAndOutOfWindowOrders() throws SQLException {
        OrderDao dao = new OrderDao(conn);
        dao.upsert(order("PO-IN-1", "OPEN", "2017-03-01", 5));
        dao.upsert(order("PO-IN-2", "OPEN", "2017-03-31", 9));
        dao.upsert(order("PO-SCHED", "SCHEDULED", "2017-03-15", 5));
        dao.upsert(order("PO-DONE", "COMPLETED", "2017-03-15", 5));
        dao.upsert(order("PO-EARLY", "OPEN", "2017-02-28", 5));
        dao.upsert(order("PO-LATE", "OPEN", "2017-04-01", 5));

        List<ProductionOrder> found = dao.findOpenDueBetween(day("2017-03-01"), day("2017-03-31"));

        List<String> ids = ids(found);
        assertEquals(2, ids.size());
        assertTrue(ids.contains("PO-IN-1"));
        assertTrue(ids.contains("PO-IN-2"));
    }

    @Test
    public void findOpenDueBetweenFillsRequiredMachineTypeFromRouting() throws SQLException {
        new RoutingDao(conn).insert(new Routing("FG-100", "CNC", new BigDecimal("1.50")));
        new OrderDao(conn).upsert(order("PO-1", "OPEN", "2017-03-10", 5));

        List<ProductionOrder> found = new OrderDao(conn).findOpenDueBetween(day("2017-03-01"), day("2017-03-31"));
        assertEquals(1, found.size());
        assertEquals("CNC", found.get(0).getRequiredMachineType());
    }

    @Test
    public void multiStepRoutingStillYieldsOneOrderWithTheFirstStepsMachineType() throws SQLException {
        RoutingDao routings = new RoutingDao(conn);
        routings.insert(new Routing("FG-100", 20, "PRESS", BigDecimal.ZERO, new BigDecimal("1")));
        routings.insert(new Routing("FG-100", 10, "CNC", BigDecimal.ZERO, new BigDecimal("1")));
        new OrderDao(conn).upsert(order("PO-1", "OPEN", "2017-03-10", 5));

        List<ProductionOrder> found = new OrderDao(conn).findOpenDueBetween(day("2017-03-01"), day("2017-03-31"));
        assertEquals(1, found.size());
        assertEquals("CNC", found.get(0).getRequiredMachineType());
        assertEquals("CNC", new OrderDao(conn).findById("PO-1").getRequiredMachineType());
    }

    @Test
    public void updateStatusChangesOnlyTheNamedOrder() throws SQLException {
        OrderDao dao = new OrderDao(conn);
        dao.upsert(order("PO-1", "OPEN", "2017-03-10", 5));
        dao.upsert(order("PO-2", "OPEN", "2017-03-10", 5));

        assertEquals(1, dao.updateStatus("PO-1", "SCHEDULED"));
        assertEquals(0, dao.updateStatus("PO-UNKNOWN", "SCHEDULED"));

        assertEquals("SCHEDULED", dao.findById("PO-1").getStatus());
        assertEquals("OPEN", dao.findById("PO-2").getStatus());
    }

    @Test
    public void countByStatusGroupsOrders() throws SQLException {
        OrderDao dao = new OrderDao(conn);
        dao.upsert(order("PO-1", "OPEN", "2017-03-10", 5));
        dao.upsert(order("PO-2", "OPEN", "2017-03-11", 5));
        dao.upsert(order("PO-3", "SCHEDULED", "2017-03-12", 5));

        Map<String, Integer> counts = dao.countByStatus();
        assertEquals(Integer.valueOf(2), counts.get("OPEN"));
        assertEquals(Integer.valueOf(1), counts.get("SCHEDULED"));
        assertNull(counts.get("COMPLETED"));
    }

    // ---- MachineDao ----

    @Test
    public void machineInsertAndFindOperationalRoundTrip() throws SQLException {
        MachineDao dao = new MachineDao(conn);
        Machine cnc = new Machine();
        cnc.setMachineId("CNC-01");
        cnc.setType("CNC");
        cnc.setCapacityPerHour(40);
        cnc.setStatus("OPERATIONAL");
        dao.insert(cnc);

        Machine press = new Machine();
        press.setMachineId("PRESS-01");
        press.setType("PRESS");
        press.setCapacityPerHour(60);
        press.setStatus("MAINTENANCE");
        dao.insert(press);

        List<Machine> operational = dao.findOperational();
        assertEquals(1, operational.size());
        Machine found = operational.get(0);
        assertEquals("CNC-01", found.getMachineId());
        assertEquals("CNC", found.getType());
        assertEquals(40, found.getCapacityPerHour());
        assertEquals("OPERATIONAL", found.getStatus());
        assertEquals(0L, found.getNextAvailable().getTime());
    }

    // ---- RoutingDao ----

    @Test
    public void routingInsertAndFindRoundTrip() throws SQLException {
        RoutingDao dao = new RoutingDao(conn);
        dao.insert(new Routing("FG-100", "CNC", new BigDecimal("1.50")));
        dao.insert(new Routing("FG-200", 2, "PRESS", new BigDecimal("20"), new BigDecimal("0.25")));
        dao.insert(new Routing("FG-200", 1, "CNC", new BigDecimal("45.5"), new BigDecimal("1.00")));

        List<Routing> found = dao.findSteps("FG-100");
        assertEquals(1, found.size());
        assertEquals(1, found.get(0).getStepNo());
        assertEquals("CNC", found.get(0).getMachineType());
        assertEquals(0, BigDecimal.ZERO.compareTo(found.get(0).getSetupMinutes()));
        assertEquals(0, new BigDecimal("1.50").compareTo(found.get(0).getMinutesPerUnit()));
        assertTrue(dao.findSteps("FG-999").isEmpty());

        Map<String, List<Routing>> all = dao.findAll();
        assertEquals(2, all.size());
        List<Routing> steps = all.get("FG-200");
        assertEquals(2, steps.size());
        assertEquals("CNC", steps.get(0).getMachineType());
        assertEquals(0, new BigDecimal("45.5").compareTo(steps.get(0).getSetupMinutes()));
        assertEquals(2, steps.get(1).getStepNo());
        assertEquals("PRESS", steps.get(1).getMachineType());
        assertEquals(0, new BigDecimal("0.25").compareTo(steps.get(1).getMinutesPerUnit()));
    }

    @Test(expected = SQLException.class)
    public void routingStepNumbersAreUniquePerProduct() throws SQLException {
        RoutingDao dao = new RoutingDao(conn);
        dao.insert(new Routing("FG-100", "CNC", new BigDecimal("1.50")));
        dao.insert(new Routing("FG-100", "PRESS", new BigDecimal("1.50")));
    }

    // ---- CalendarDao ----

    @Test
    public void shiftsAndDowntimeRoundTripPerMachine() throws SQLException {
        seedOrdersAndMachines();
        CalendarDao dao = new CalendarDao(conn);
        dao.insertShift(new ShiftWindow("CNC-01", 2, 360, 840));
        dao.insertShift(new ShiftWindow("CNC-01", 1, 840, 1320));
        dao.insertShift(new ShiftWindow("CNC-01", 1, 360, 840));
        long first = dao.insertDowntime(new Downtime("CNC-02", at("2017-03-06 10:00"), at("2017-03-06 14:00"),
                "Spindle service"));
        long second = dao.insertDowntime(new Downtime("CNC-02", at("2017-02-01 10:00"), at("2017-02-01 11:00"),
                "Old window"));
        assertEquals(first + 1, second);

        Map<String, List<ShiftWindow>> shifts = dao.findShifts();
        assertEquals(1, shifts.size());
        List<ShiftWindow> cnc1 = shifts.get("CNC-01");
        assertEquals(3, cnc1.size());
        assertEquals(1, cnc1.get(0).getDayOfWeek());
        assertEquals(360, cnc1.get(0).getStartMinute());
        assertEquals(840, cnc1.get(0).getEndMinute());
        assertEquals(840, cnc1.get(1).getStartMinute());
        assertEquals(2, cnc1.get(2).getDayOfWeek());

        Map<String, List<Downtime>> down = dao.findDowntimeEndingAfter(at("2017-03-01 00:00"));
        assertEquals(1, down.size());
        assertEquals(1, down.get("CNC-02").size());
        Downtime d = down.get("CNC-02").get(0);
        assertEquals(at("2017-03-06 10:00").getTime(), d.getStartTime().getTime());
        assertEquals(at("2017-03-06 14:00").getTime(), d.getEndTime().getTime());
        assertEquals("Spindle service", d.getReason());
    }

    @Test
    public void shiftOutsideTheDayIsRejectedByTheSchema() throws SQLException {
        seedOrdersAndMachines();
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) "
                + "VALUES ('CNC-01', 1, 1320, 1500)")) {
            ps.executeUpdate();
            throw new AssertionError("shift past midnight was accepted");
        } catch (SQLException expected) {
            // ck_shift_minutes
        }
    }

    // ---- BomDao ----

    private void insertMaterial(String id) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO material_inventory (material_id, material_name) VALUES (?, ?)")) {
            ps.setString(1, id);
            ps.setString(2, id + " name");
            ps.executeUpdate();
        }
    }

    @Test
    public void bomInsertAndFindRoundTrip() throws SQLException {
        insertMaterial("RM-STEEL");
        insertMaterial("RM-BOLT");
        BomDao dao = new BomDao(conn);
        dao.insert(new BomLine("FG-100", "RM-STEEL", new BigDecimal("2.250")));
        dao.insert(new BomLine("FG-100", "RM-BOLT", new BigDecimal("4")));
        dao.insert(new BomLine("FG-200", "RM-STEEL", new BigDecimal("1")));

        List<BomLine> lines = dao.findByProduct("FG-100");
        assertEquals(2, lines.size());
        assertEquals("RM-BOLT", lines.get(0).getMaterialId());
        assertEquals(0, new BigDecimal("4").compareTo(lines.get(0).getQtyPerUnit()));
        assertEquals("RM-STEEL", lines.get(1).getMaterialId());
        assertEquals(0, new BigDecimal("2.250").compareTo(lines.get(1).getQtyPerUnit()));
        assertTrue(dao.findByProduct("FG-999").isEmpty());

        Map<String, List<BomLine>> all = dao.findAll();
        assertEquals(2, all.size());
        assertEquals(2, all.get("FG-100").size());
        assertEquals(1, all.get("FG-200").size());
    }

    @Test(expected = SQLException.class)
    public void bomLineForUnknownMaterialIsRejected() throws SQLException {
        new BomDao(conn).insert(new BomLine("FG-100", "RM-MISSING", BigDecimal.ONE));
    }

    // ---- MaterialDao ----

    private static Material material(String id, int onHand, int reserved, int reorderLevel) {
        Material m = new Material();
        m.setMaterialId(id);
        m.setMaterialName(id + " name");
        m.setQuantityOnHand(onHand);
        m.setQuantityReserved(reserved);
        m.setReorderLevel(reorderLevel);
        m.setUnitOfMeasure("KG");
        m.setWarehouseLocation("WH-A1");
        return m;
    }

    @Test
    public void materialInsertAndFindRoundTrip() throws SQLException {
        MaterialDao dao = new MaterialDao(conn);
        dao.insert(material("RM-STEEL", 500, 20, 100));

        Material found = dao.find("RM-STEEL");
        assertNotNull(found);
        assertEquals("RM-STEEL name", found.getMaterialName());
        assertEquals(500, found.getQuantityOnHand());
        assertEquals(20, found.getQuantityReserved());
        assertEquals(480, found.getAvailable());
        assertEquals(100, found.getReorderLevel());
        assertEquals("KG", found.getUnitOfMeasure());
        assertEquals("WH-A1", found.getWarehouseLocation());
        assertNull(dao.find("RM-MISSING"));
        assertNull(dao.findForUpdate("RM-MISSING"));
        assertEquals(480, dao.findForUpdate("RM-STEEL").getAvailable());
    }

    @Test
    public void materialStockUpdateAndFindAll() throws SQLException {
        MaterialDao dao = new MaterialDao(conn);
        dao.insert(material("RM-STEEL", 500, 0, 100));
        dao.insert(material("RM-BOLT", 50, 0, 100));

        assertEquals(1, dao.updateStock("RM-STEEL", 450, 30));
        assertEquals(0, dao.updateStock("RM-MISSING", 1, 0));

        Material steel = dao.find("RM-STEEL");
        assertEquals(450, steel.getQuantityOnHand());
        assertEquals(30, steel.getQuantityReserved());

        List<Material> all = dao.findAll();
        assertEquals(2, all.size());
        assertEquals("RM-BOLT", all.get(0).getMaterialId());
        assertEquals("RM-STEEL", all.get(1).getMaterialId());
    }

    @Test
    public void materialBelowReorderLevelComparesAvailableStock() throws SQLException {
        MaterialDao dao = new MaterialDao(conn);
        dao.insert(material("RM-A", 200, 0, 100));
        dao.insert(material("RM-B", 200, 100, 100));
        dao.insert(material("RM-C", 200, 150, 100));
        dao.insert(material("RM-D", 99, 0, 100));

        List<Material> below = dao.belowReorderLevel();
        assertEquals(3, below.size());
        assertEquals("RM-B", below.get(0).getMaterialId());
        assertEquals("RM-C", below.get(1).getMaterialId());
        assertEquals("RM-D", below.get(2).getMaterialId());
    }

    @Test
    public void movementIdsComeFromTheSequenceAndRoundTrip() throws SQLException {
        MaterialDao dao = new MaterialDao(conn);
        dao.insert(material("RM-STEEL", 500, 0, 100));

        long expectedFirst = Sequences.next(conn, "seq_movement") + 1;
        long first = dao.insertMovement(new InventoryMovement("RM-STEEL", "RECEIPT", 40, null));
        long second = dao.insertMovement(new InventoryMovement("RM-STEEL", "RESERVE", 15, "PO-1"));

        assertEquals(expectedFirst, first);
        assertEquals(first + 1, second);

        List<InventoryMovement> moves = dao.findMovements("RM-STEEL");
        assertEquals(2, moves.size());
        assertEquals(first, moves.get(0).getMovementId());
        assertEquals("RECEIPT", moves.get(0).getMovementType());
        assertEquals(40, moves.get(0).getQuantity());
        assertNull(moves.get(0).getOrderId());
        assertNotNull(moves.get(0).getCreatedAt());
        assertEquals(second, moves.get(1).getMovementId());
        assertEquals("RESERVE", moves.get(1).getMovementType());
        assertEquals("PO-1", moves.get(1).getOrderId());
    }

    @Test
    public void reservedForOrderNetsReservationsReleasesAndIssues() throws SQLException {
        MaterialDao dao = new MaterialDao(conn);
        dao.insert(material("RM-STEEL", 500, 0, 100));
        dao.insertMovement(new InventoryMovement("RM-STEEL", "RESERVE", 100, "PO-1"));
        dao.insertMovement(new InventoryMovement("RM-STEEL", "RELEASE", 30, "PO-1"));
        dao.insertMovement(new InventoryMovement("RM-STEEL", "ISSUE", 20, "PO-1"));
        dao.insertMovement(new InventoryMovement("RM-STEEL", "RESERVE", 7, "PO-2"));

        assertEquals(50, dao.reservedFor("RM-STEEL", "PO-1"));
        assertEquals(7, dao.reservedFor("RM-STEEL", "PO-2"));
        assertEquals(0, dao.reservedFor("RM-STEEL", "PO-3"));

        // An issue larger than the outstanding reservation does not carry a deficit forward.
        dao.insertMovement(new InventoryMovement("RM-STEEL", "ISSUE", 80, "PO-1"));
        dao.insertMovement(new InventoryMovement("RM-STEEL", "RESERVE", 10, "PO-1"));
        assertEquals(10, dao.reservedFor("RM-STEEL", "PO-1"));
    }

    @Test(expected = SQLException.class)
    public void movementTypeIsConstrained() throws SQLException {
        MaterialDao dao = new MaterialDao(conn);
        dao.insert(material("RM-STEEL", 500, 0, 100));
        dao.insertMovement(new InventoryMovement("RM-STEEL", "SCRAP", 1, null));
    }

    // ---- ScheduleDao ----

    private static Date at(String yyyyMmDdHhMm) {
        try {
            return new SimpleDateFormat("yyyy-MM-dd HH:mm").parse(yyyyMmDdHhMm);
        } catch (ParseException e) {
            throw new IllegalArgumentException(e);
        }
    }

    private static ScheduleEntry entry(String orderId, String machineId, String start, String end) {
        ScheduleEntry e = new ScheduleEntry();
        e.setOrderId(orderId);
        e.setMachineId(machineId);
        e.setStartTime(at(start));
        e.setEndTime(at(end));
        e.setStatus("SCHEDULED");
        return e;
    }

    private void seedOrdersAndMachines() throws SQLException {
        OrderDao orders = new OrderDao(conn);
        orders.upsert(order("PO-1", "OPEN", "2017-03-10", 5));
        orders.upsert(order("PO-2", "OPEN", "2017-03-10", 5));
        orders.upsert(order("PO-3", "OPEN", "2017-03-10", 5));
        MachineDao machines = new MachineDao(conn);
        for (String id : new String[] {"CNC-01", "CNC-02"}) {
            Machine m = new Machine();
            m.setMachineId(id);
            m.setType("CNC");
            m.setCapacityPerHour(40);
            m.setStatus("OPERATIONAL");
            machines.insert(m);
        }
    }

    @Test
    public void scheduleInsertBatchAssignsConsecutiveSequenceIds() throws SQLException {
        seedOrdersAndMachines();
        ScheduleDao dao = new ScheduleDao(conn);
        List<ScheduleEntry> batch = new ArrayList<>();
        batch.add(entry("PO-1", "CNC-01", "2017-03-01 08:00", "2017-03-01 10:00"));
        batch.add(entry("PO-2", "CNC-02", "2017-03-01 08:00", "2017-03-01 09:30"));

        long expectedFirst = Sequences.next(conn, "seq_schedule") + 1;
        List<Long> ids = dao.insertBatch(batch);

        assertEquals(2, ids.size());
        assertEquals(expectedFirst, ids.get(0).longValue());
        assertEquals(expectedFirst + 1, ids.get(1).longValue());
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT order_id, machine_id, start_time, end_time, status FROM production_schedule "
                + "WHERE schedule_id = ?")) {
            ps.setLong(1, ids.get(1));
            try (ResultSet rs = ps.executeQuery()) {
                assertTrue(rs.next());
                assertEquals("PO-2", rs.getString(1));
                assertEquals("CNC-02", rs.getString(2));
                assertEquals(at("2017-03-01 08:00").getTime(), rs.getTimestamp(3).getTime());
                assertEquals(at("2017-03-01 09:30").getTime(), rs.getTimestamp(4).getTime());
                assertEquals("SCHEDULED", rs.getString(5));
            }
        }
        assertEquals(2, countRows("SELECT COUNT(*) FROM production_schedule", null));
    }

    @Test
    public void scheduleInsertBatchStoresStepAndSegmentType() throws SQLException {
        seedOrdersAndMachines();
        ScheduleEntry setup = entry("PO-1", "CNC-01", "2017-03-01 08:00", "2017-03-01 08:30");
        setup.setStepNo(2);
        setup.setSegmentType(ScheduleEntry.SETUP);
        List<ScheduleEntry> batch = new ArrayList<>();
        batch.add(setup);
        batch.add(entry("PO-1", "CNC-01", "2017-03-01 08:30", "2017-03-01 10:00"));
        new ScheduleDao(conn).insertBatch(batch);

        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT step_no, segment_type FROM production_schedule ORDER BY start_time");
             ResultSet rs = ps.executeQuery()) {
            assertTrue(rs.next());
            assertEquals(2, rs.getInt(1));
            assertEquals("SETUP", rs.getString(2));
            assertTrue(rs.next());
            assertEquals(1, rs.getInt(1));
            assertEquals("RUN", rs.getString(2));
        }
    }

    @Test
    public void scheduleInsertBatchOfNothingWritesNothing() throws SQLException {
        assertTrue(new ScheduleDao(conn).insertBatch(new ArrayList<ScheduleEntry>()).isEmpty());
        assertEquals(0, countRows("SELECT COUNT(*) FROM production_schedule", null));
    }

    @Test
    public void hoursByMachineSumsDurationsClippedToTheWindow() throws SQLException {
        seedOrdersAndMachines();
        ScheduleDao dao = new ScheduleDao(conn);
        List<ScheduleEntry> batch = new ArrayList<>();
        batch.add(entry("PO-1", "CNC-01", "2017-03-01 08:00", "2017-03-01 10:00"));
        batch.add(entry("PO-2", "CNC-01", "2017-03-01 10:00", "2017-03-01 11:30"));
        // Starts before the window: only 06:00-07:15 inside it counts.
        batch.add(entry("PO-3", "CNC-02", "2017-02-28 22:00", "2017-03-01 07:15"));
        dao.insertBatch(batch);

        Map<String, BigDecimal> hours = dao.hoursByMachine(at("2017-03-01 06:00"), at("2017-03-02 00:00"));

        assertEquals(2, hours.size());
        assertEquals(0, new BigDecimal("3.50").compareTo(hours.get("CNC-01")));
        assertEquals(0, new BigDecimal("1.25").compareTo(hours.get("CNC-02")));
        assertTrue(dao.hoursByMachine(at("2017-04-01 00:00"), at("2017-04-02 00:00")).isEmpty());
    }

    @Test
    public void latestEndByMachineReportsWhenEachMachineIsFree() throws SQLException {
        seedOrdersAndMachines();
        ScheduleDao dao = new ScheduleDao(conn);
        List<ScheduleEntry> batch = new ArrayList<>();
        batch.add(entry("PO-1", "CNC-01", "2017-03-01 08:00", "2017-03-01 10:00"));
        batch.add(entry("PO-2", "CNC-01", "2017-03-01 10:00", "2017-03-01 11:30"));
        dao.insertBatch(batch);

        Map<String, Date> latest = dao.latestEndByMachine();
        assertEquals(1, latest.size());
        assertEquals(at("2017-03-01 11:30").getTime(), latest.get("CNC-01").getTime());
    }

    @Test
    public void lastProductByMachineIsTheProductOfTheLatestRow() throws SQLException {
        seedOrdersAndMachines();
        OrderDao orders = new OrderDao(conn);
        ProductionOrder other = order("PO-9", "OPEN", "2017-03-10", 5);
        other.setProductId("FG-200");
        orders.upsert(other);
        ScheduleDao dao = new ScheduleDao(conn);
        List<ScheduleEntry> batch = new ArrayList<>();
        batch.add(entry("PO-9", "CNC-01", "2017-03-01 10:00", "2017-03-01 11:30"));
        batch.add(entry("PO-1", "CNC-01", "2017-03-01 08:00", "2017-03-01 10:00"));
        batch.add(entry("PO-2", "CNC-02", "2017-03-01 08:00", "2017-03-01 10:00"));
        dao.insertBatch(batch);

        Map<String, String> last = dao.lastProductByMachine();
        assertEquals(2, last.size());
        assertEquals("FG-200", last.get("CNC-01"));
        assertEquals("FG-100", last.get("CNC-02"));
    }

    // ---- QualityDao ----

    private static QualityCheck check(String orderId, String result, int defects) {
        QualityCheck c = new QualityCheck();
        c.setOrderId(orderId);
        c.setInspectorId("QA-7");
        c.setCheckType("VISUAL");
        c.setResult(result);
        c.setDefectsFound(defects);
        return c;
    }

    @Test
    public void qualityCheckInsertUsesTheSequenceAndRoundTrips() throws SQLException {
        new OrderDao(conn).upsert(order("PO-1", "OPEN", "2017-03-10", 5));
        QualityDao dao = new QualityDao(conn);

        long expectedFirst = Sequences.next(conn, "seq_quality_check") + 1;
        QualityCheck first = check("PO-1", "FAIL", 3);
        first.setNotes("burr on flange");
        long firstId = dao.insert(first);
        long secondId = dao.insert(check("PO-1", "PASS", 0));

        assertEquals(expectedFirst, firstId);
        assertEquals(firstId + 1, secondId);

        List<QualityCheck> found = dao.findByOrder("PO-1");
        assertEquals(2, found.size());
        QualityCheck c = found.get(0);
        assertEquals(firstId, c.getCheckId());
        assertEquals("PO-1", c.getOrderId());
        assertEquals("QA-7", c.getInspectorId());
        assertEquals("VISUAL", c.getCheckType());
        assertEquals("FAIL", c.getResult());
        assertEquals(3, c.getDefectsFound());
        assertEquals("burr on flange", c.getNotes());
        assertNotNull(c.getCheckedAt());
        assertEquals(secondId, found.get(1).getCheckId());
        assertNull(found.get(1).getNotes());
        assertTrue(dao.findByOrder("PO-2").isEmpty());
    }

    @Test
    public void qualityCountsArePerOrderAndOrderedById() throws SQLException {
        OrderDao orders = new OrderDao(conn);
        orders.upsert(order("PO-2", "OPEN", "2017-03-10", 5));
        orders.upsert(order("PO-1", "OPEN", "2017-03-10", 5));
        orders.upsert(order("PO-3", "OPEN", "2017-03-10", 5));
        QualityDao dao = new QualityDao(conn);
        dao.insert(check("PO-2", "PASS", 0));
        dao.insert(check("PO-1", "PASS", 0));
        dao.insert(check("PO-1", "FAIL", 2));
        dao.insert(check("PO-1", "PASS", 0));

        QualityDao.Counts one = dao.countsFor("PO-1");
        assertEquals(2, one.getPassed());
        assertEquals(1, one.getFailed());
        assertEquals(3, one.getTotal());
        assertEquals(0, dao.countsFor("PO-3").getTotal());

        Map<String, QualityDao.Counts> all = dao.countsByOrder();
        assertEquals(2, all.size());
        List<String> keys = new ArrayList<>(all.keySet());
        assertEquals("PO-1", keys.get(0));
        assertEquals("PO-2", keys.get(1));
        assertEquals(1, all.get("PO-2").getPassed());
        assertEquals(0, all.get("PO-2").getFailed());
    }

    @Test(expected = SQLException.class)
    public void qualityCheckForUnknownOrderViolatesTheForeignKey() throws SQLException {
        new QualityDao(conn).insert(check("PO-MISSING", "PASS", 0));
    }

    // ---- Sequences ----

    @Test
    public void sequenceValuesIncrease() throws SQLException {
        long first = Sequences.next(conn, "seq_schedule");
        long second = Sequences.next(conn, "seq_schedule");
        long third = Sequences.next(conn, "seq_schedule");
        assertTrue(second > first);
        assertTrue(third > second);
    }

    @Test(expected = IllegalArgumentException.class)
    public void sequenceNameMustBeAPlainIdentifier() throws SQLException {
        Sequences.next(conn, "seq_schedule FROM dual; DROP TABLE machines --");
    }
}
