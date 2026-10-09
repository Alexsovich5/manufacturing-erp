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
import com.example.erp.model.Machine;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.Routing;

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
        dao.insert(new Routing("FG-200", "PRESS", new BigDecimal("0.25")));

        Routing found = dao.find("FG-100");
        assertEquals("CNC", found.getMachineType());
        assertEquals(0, new BigDecimal("1.50").compareTo(found.getMinutesPerUnit()));
        assertNull(dao.find("FG-999"));

        Map<String, Routing> all = dao.findAll();
        assertEquals(2, all.size());
        assertEquals("PRESS", all.get("FG-200").getMachineType());
        assertEquals(0, new BigDecimal("0.25").compareTo(all.get("FG-200").getMinutesPerUnit()));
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
