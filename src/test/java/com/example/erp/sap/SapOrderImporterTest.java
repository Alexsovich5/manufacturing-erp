package com.example.erp.sap;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.TestDatabase;
import com.example.erp.inventory.InventoryManager;
import com.example.erp.model.Material;
import com.example.erp.model.ProductionOrder;

public class SapOrderImporterTest {

    private Connection conn;

    @Before
    public void setUp() throws SQLException {
        conn = TestDatabase.open();
    }

    @After
    public void tearDown() throws SQLException {
        TestDatabase.close(conn);
    }

    private static Date day(String yyyyMMdd) throws ParseException {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd");
        f.setLenient(false);
        return f.parse(yyyyMMdd);
    }

    private int count(String where) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM production_orders " + where);
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static SapProductionOrder sapOrder(String aufnr, String stat, int gamng, int igmng) throws ParseException {
        SapProductionOrder o = new SapProductionOrder();
        o.setOrderNumber(aufnr);
        o.setPlant("1000");
        o.setOrderType("PP01");
        o.setSystemStatus(stat);
        o.setMaterial("FG-100");
        o.setOrderQuantity(gamng);
        o.setConfirmedYield(igmng);
        o.setScheduledStart(day("20170301"));
        o.setScheduledFinish(day("20170303"));
        return o;
    }

    /** A source whose orders a test can change between imports. */
    private static class ListSource implements SapOrderSource {
        final List<SapProductionOrder> orders = new ArrayList<>();
        String lastPlant;

        @Override
        public List<SapProductionOrder> fetchOrders(String plant, Date from, Date to) {
            lastPlant = plant;
            return new ArrayList<>(orders);
        }
    }

    @Test
    public void importsFixtureOrdersWithSapSourceAndMappedFields() throws Exception {
        SapOrderImporter importer = new SapOrderImporter(conn, new FakeSapGateway("classpath:sap-fixtures"));

        int n = importer.importOrders("1000", day("20170301"), day("20170331"));

        assertEquals(7, n);
        assertEquals(7, count("WHERE source = 'SAP'"));
        assertEquals(0, count("WHERE source <> 'SAP'"));

        ProductionOrder o = new OrderDao(conn).findById("000001000103");
        assertEquals("FG-200", o.getProductId());
        assertEquals("1000", o.getPlant());
        assertEquals(300, o.getQuantity());
        assertEquals(120, o.getConfirmedQty());
        assertEquals("IN_PROGRESS", o.getStatus());
        assertEquals(5, o.getPriority());
        assertEquals("SAP", o.getSource());
        assertEquals(day("20170310"), o.getDueDate());

        assertEquals("COMPLETED", new OrderDao(conn).findById("000001000105").getStatus());
        assertEquals("OPEN", new OrderDao(conn).findById("000001000104").getStatus());
    }

    @Test
    public void reimportIsIdempotent() throws Exception {
        SapOrderImporter importer = new SapOrderImporter(conn, new FakeSapGateway("classpath:sap-fixtures"));

        importer.importOrders("2000", day("20170301"), day("20170331"));
        int afterFirst = count("");
        int second = importer.importOrders("2000", day("20170301"), day("20170331"));

        assertEquals(5, afterFirst);
        assertEquals(5, second);
        assertEquals(afterFirst, count(""));
    }

    @Test
    public void reimportUpdatesConfirmedQuantityAndStatus() throws Exception {
        ListSource source = new ListSource();
        source.orders.add(sapOrder("000001000001", "REL", 100, 0));
        SapOrderImporter importer = new SapOrderImporter(conn, source);

        importer.importOrders("1000", day("20170301"), day("20170331"));
        assertEquals("OPEN", new OrderDao(conn).findById("000001000001").getStatus());

        source.orders.clear();
        source.orders.add(sapOrder("000001000001", "PCNF", 100, 40));
        importer.importOrders("1000", day("20170301"), day("20170331"));

        ProductionOrder o = new OrderDao(conn).findById("000001000001");
        assertEquals(40, o.getConfirmedQty());
        assertEquals("IN_PROGRESS", o.getStatus());
        assertEquals(1, count(""));
        assertEquals("1000", source.lastPlant);
    }

    @Test
    public void reimportKeepsLocallyScheduledOrderScheduled() throws Exception {
        ListSource source = new ListSource();
        source.orders.add(sapOrder("000001000001", "REL", 100, 0));
        SapOrderImporter importer = new SapOrderImporter(conn, source);
        importer.importOrders("1000", day("20170301"), day("20170331"));
        new OrderDao(conn).updateStatus("000001000001", "SCHEDULED");

        importer.importOrders("1000", day("20170301"), day("20170331"));

        assertEquals("SCHEDULED", new OrderDao(conn).findById("000001000001").getStatus());
    }

    @Test
    public void reimportMovesScheduledOrderForwardWhenSapReportsProgress() throws Exception {
        ListSource source = new ListSource();
        source.orders.add(sapOrder("000001000001", "REL", 100, 0));
        SapOrderImporter importer = new SapOrderImporter(conn, source);
        importer.importOrders("1000", day("20170301"), day("20170331"));
        new OrderDao(conn).updateStatus("000001000001", "SCHEDULED");

        source.orders.clear();
        source.orders.add(sapOrder("000001000001", "PCNF", 100, 30));
        importer.importOrders("1000", day("20170301"), day("20170331"));

        assertEquals("IN_PROGRESS", new OrderDao(conn).findById("000001000001").getStatus());
    }

    private void stock(String materialId, int onHand) throws SQLException {
        Material m = new Material();
        m.setMaterialId(materialId);
        m.setMaterialName(materialId);
        m.setQuantityOnHand(onHand);
        m.setReorderLevel(0);
        new MaterialDao(conn).insert(m);
    }

    private int reserved(String materialId) throws SQLException {
        return new MaterialDao(conn).find(materialId).getQuantityReserved();
    }

    /** Imports one REL order and books it as the scheduler would: SCHEDULED with stock reserved. */
    private ListSource scheduledOrderWithReservations() throws Exception {
        stock("RM-STEEL", 1000);
        stock("RM-BOLT", 500);
        ListSource source = new ListSource();
        source.orders.add(sapOrder("000001000001", "REL", 100, 0));
        new SapOrderImporter(conn, source).importOrders("1000", day("20170301"), day("20170331"));
        new OrderDao(conn).updateStatus("000001000001", "SCHEDULED");
        InventoryManager inventory = new InventoryManager(conn);
        inventory.reserve("RM-STEEL", 200, "000001000001");
        inventory.reserve("RM-BOLT", 400, "000001000001");
        return source;
    }

    @Test
    public void sapCompletionReleasesStockStillReservedForTheOrder() throws Exception {
        ListSource source = scheduledOrderWithReservations();
        // Part of the steel was issued to the order before SAP closed it.
        new InventoryManager(conn).issue("RM-STEEL", 150, "000001000001");
        stock("RM-OTHER", 50);
        new InventoryManager(conn).reserve("RM-OTHER", 30, "000001000999");

        source.orders.clear();
        source.orders.add(sapOrder("000001000001", "TECO", 100, 100));
        new SapOrderImporter(conn, source).importOrders("1000", day("20170301"), day("20170331"));

        assertEquals("COMPLETED", new OrderDao(conn).findById("000001000001").getStatus());
        assertEquals(0, reserved("RM-STEEL"));
        assertEquals(850, new MaterialDao(conn).find("RM-STEEL").getQuantityOnHand());
        assertEquals(0, reserved("RM-BOLT"));
        assertEquals(500, new MaterialDao(conn).find("RM-BOLT").getAvailable());
        assertEquals("another order's reservation is untouched", 30, reserved("RM-OTHER"));
        assertTrue(new MaterialDao(conn).outstandingReservations("000001000001").isEmpty());
    }

    @Test
    public void reimportOfCompletedOrderReleasesNothingTwice() throws Exception {
        ListSource source = scheduledOrderWithReservations();
        source.orders.clear();
        source.orders.add(sapOrder("000001000001", "CNF", 100, 100));
        SapOrderImporter importer = new SapOrderImporter(conn, source);
        importer.importOrders("1000", day("20170301"), day("20170331"));
        int movements = new MaterialDao(conn).findMovements("RM-STEEL").size();

        importer.importOrders("1000", day("20170301"), day("20170331"));

        assertEquals(movements, new MaterialDao(conn).findMovements("RM-STEEL").size());
        assertEquals(0, reserved("RM-STEEL"));
    }

    @Test
    public void sapProgressKeepsReservations() throws Exception {
        ListSource source = scheduledOrderWithReservations();
        source.orders.clear();
        source.orders.add(sapOrder("000001000001", "PCNF", 100, 40));

        new SapOrderImporter(conn, source).importOrders("1000", day("20170301"), day("20170331"));

        assertEquals(200, reserved("RM-STEEL"));
        assertEquals(400, reserved("RM-BOLT"));
    }

    @Test
    public void reimportKeepsLocalPriority() throws Exception {
        ListSource source = new ListSource();
        source.orders.add(sapOrder("000001000001", "REL", 100, 0));
        SapOrderImporter importer = new SapOrderImporter(conn, source);
        importer.importOrders("1000", day("20170301"), day("20170331"));
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE production_orders SET priority = 9 WHERE order_id = '000001000001'")) {
            ps.executeUpdate();
        }

        importer.importOrders("1000", day("20170301"), day("20170331"));

        assertEquals(9, new OrderDao(conn).findById("000001000001").getPriority());
    }

    @Test
    public void importDoesNotCommit() throws Exception {
        SapOrderImporter importer = new SapOrderImporter(conn, new FakeSapGateway("classpath:sap-fixtures"));
        importer.importOrders("1000", day("20170301"), day("20170331"));
        assertEquals(7, count(""));

        conn.rollback();

        assertEquals(0, count(""));
    }
}
