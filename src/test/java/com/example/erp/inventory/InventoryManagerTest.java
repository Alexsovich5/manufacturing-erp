package com.example.erp.inventory;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;

import com.example.erp.db.MaterialDao;
import com.example.erp.db.TestDatabase;
import com.example.erp.model.InventoryMovement;
import com.example.erp.model.Material;

public class InventoryManagerTest {

    private Connection conn;
    private InventoryManager inventory;
    private MaterialDao materials;

    @Before
    public void setUp() throws SQLException {
        conn = TestDatabase.open();
        materials = new MaterialDao(conn);
        materials.insert(material("RM-STEEL", 500, 0, 100));
        materials.insert(material("RM-BOLT", 80, 0, 100));
        materials.insert(material("RM-PAINT", 150, 0, 100));
        conn.commit();
        inventory = new InventoryManager(conn);
    }

    @After
    public void tearDown() throws SQLException {
        TestDatabase.close(conn);
    }

    private static Material material(String id, int onHand, int reserved, int reorderLevel) {
        Material m = new Material();
        m.setMaterialId(id);
        m.setMaterialName(id + " name");
        m.setQuantityOnHand(onHand);
        m.setQuantityReserved(reserved);
        m.setReorderLevel(reorderLevel);
        m.setUnitOfMeasure("EA");
        m.setWarehouseLocation("WH-1");
        return m;
    }

    private Material stock(String id) throws SQLException {
        return materials.find(id);
    }

    private int movementCount() throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement("SELECT COUNT(*) FROM inventory_movements");
             ResultSet rs = ps.executeQuery()) {
            rs.next();
            return rs.getInt(1);
        }
    }

    private static List<String> ids(List<Material> list) {
        List<String> ids = new ArrayList<>();
        for (Material m : list) {
            ids.add(m.getMaterialId());
        }
        return ids;
    }

    private void expectInsufficient(Runnable call) {
        try {
            call.run();
            fail("expected InsufficientStockException");
        } catch (InsufficientStockException expected) {
            // expected
        }
    }

    private interface SqlCall {
        void run() throws SQLException;
    }

    private static Runnable unchecked(final SqlCall call) {
        return new Runnable() {
            @Override
            public void run() {
                try {
                    call.run();
                } catch (SQLException e) {
                    throw new RuntimeException(e);
                }
            }
        };
    }

    @Test
    public void receiveIncreasesOnHandAndWritesReceipt() throws SQLException {
        inventory.receive("RM-STEEL", 40);

        assertEquals(540, stock("RM-STEEL").getQuantityOnHand());
        assertEquals(0, stock("RM-STEEL").getQuantityReserved());
        List<InventoryMovement> moves = materials.findMovements("RM-STEEL");
        assertEquals(1, moves.size());
        assertEquals("RECEIPT", moves.get(0).getMovementType());
        assertEquals(40, moves.get(0).getQuantity());
        assertNull(moves.get(0).getOrderId());
    }

    @Test
    public void receiveBeyondIntRangeIsRejectedAndWritesNothing() throws SQLException {
        try {
            inventory.receive("RM-STEEL", Integer.MAX_VALUE);
            fail("expected an on-hand overflow to be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("RM-STEEL"));
            assertFalse(expected.getMessage(), expected.getMessage().matches("(?s).*-\\d.*"));
        }
        assertEquals(500, stock("RM-STEEL").getQuantityOnHand());
        assertEquals(0, movementCount());
    }

    @Test
    public void reserveLowersAvailableButNotOnHand() throws SQLException {
        inventory.reserve("RM-STEEL", 120, "PO-1");

        Material m = stock("RM-STEEL");
        assertEquals(500, m.getQuantityOnHand());
        assertEquals(120, m.getQuantityReserved());
        assertEquals(380, inventory.available("RM-STEEL"));
        List<InventoryMovement> moves = materials.findMovements("RM-STEEL");
        assertEquals(1, moves.size());
        assertEquals("RESERVE", moves.get(0).getMovementType());
        assertEquals(120, moves.get(0).getQuantity());
        assertEquals("PO-1", moves.get(0).getOrderId());
    }

    @Test
    public void reserveBeyondAvailableThrowsAndWritesNothing() throws SQLException {
        inventory.reserve("RM-STEEL", 450, "PO-1");
        int before = movementCount();

        expectInsufficient(unchecked(new SqlCall() {
            @Override
            public void run() throws SQLException {
                inventory.reserve("RM-STEEL", 51, "PO-2");
            }
        }));

        assertEquals(450, stock("RM-STEEL").getQuantityReserved());
        assertEquals(50, inventory.available("RM-STEEL"));
        assertEquals(before, movementCount());
    }

    @Test
    public void releaseRestoresAvailable() throws SQLException {
        inventory.reserve("RM-STEEL", 200, "PO-1");
        inventory.release("RM-STEEL", 150, "PO-1");

        Material m = stock("RM-STEEL");
        assertEquals(500, m.getQuantityOnHand());
        assertEquals(50, m.getQuantityReserved());
        assertEquals(450, inventory.available("RM-STEEL"));
        List<InventoryMovement> moves = materials.findMovements("RM-STEEL");
        assertEquals(2, moves.size());
        assertEquals("RELEASE", moves.get(1).getMovementType());
        assertEquals(150, moves.get(1).getQuantity());
    }

    @Test
    public void releaseMoreThanTheOrderReservedThrows() throws SQLException {
        inventory.reserve("RM-STEEL", 100, "PO-1");
        inventory.reserve("RM-STEEL", 100, "PO-2");

        expectInsufficient(unchecked(new SqlCall() {
            @Override
            public void run() throws SQLException {
                inventory.release("RM-STEEL", 101, "PO-1");
            }
        }));
        assertEquals(200, stock("RM-STEEL").getQuantityReserved());
        assertEquals(2, movementCount());
    }

    @Test
    public void issueAgainstReservationLowersOnHandAndReserved() throws SQLException {
        inventory.reserve("RM-STEEL", 100, "PO-1");
        inventory.issue("RM-STEEL", 100, "PO-1");

        Material m = stock("RM-STEEL");
        assertEquals(400, m.getQuantityOnHand());
        assertEquals(0, m.getQuantityReserved());
        assertEquals(400, inventory.available("RM-STEEL"));
        List<InventoryMovement> moves = materials.findMovements("RM-STEEL");
        assertEquals("ISSUE", moves.get(1).getMovementType());
        assertEquals("PO-1", moves.get(1).getOrderId());
    }

    @Test
    public void issueWithoutReservationUsesFreeStockOnly() throws SQLException {
        inventory.reserve("RM-STEEL", 300, "PO-1");
        inventory.issue("RM-STEEL", 200, null);

        Material m = stock("RM-STEEL");
        assertEquals(300, m.getQuantityOnHand());
        assertEquals(300, m.getQuantityReserved());

        expectInsufficient(unchecked(new SqlCall() {
            @Override
            public void run() throws SQLException {
                inventory.issue("RM-STEEL", 1, "PO-OTHER");
            }
        }));
        assertEquals(300, stock("RM-STEEL").getQuantityOnHand());
    }

    @Test
    public void issueBelowZeroThrowsAndWritesNothing() throws SQLException {
        expectInsufficient(unchecked(new SqlCall() {
            @Override
            public void run() throws SQLException {
                inventory.issue("RM-BOLT", 81, null);
            }
        }));
        assertEquals(80, stock("RM-BOLT").getQuantityOnHand());
        assertEquals(0, movementCount());
    }

    @Test
    public void nonPositiveQuantitiesAreRejected() throws SQLException {
        final int[] quantities = {0, -5};
        for (final int qty : quantities) {
            expectInsufficient(unchecked(new SqlCall() {
                @Override
                public void run() throws SQLException {
                    inventory.receive("RM-STEEL", qty);
                }
            }));
            expectInsufficient(unchecked(new SqlCall() {
                @Override
                public void run() throws SQLException {
                    inventory.issue("RM-STEEL", qty, null);
                }
            }));
            expectInsufficient(unchecked(new SqlCall() {
                @Override
                public void run() throws SQLException {
                    inventory.reserve("RM-STEEL", qty, "PO-1");
                }
            }));
            expectInsufficient(unchecked(new SqlCall() {
                @Override
                public void run() throws SQLException {
                    inventory.release("RM-STEEL", qty, "PO-1");
                }
            }));
        }
        assertEquals(500, stock("RM-STEEL").getQuantityOnHand());
        assertEquals(0, stock("RM-STEEL").getQuantityReserved());
        assertEquals(0, movementCount());
    }

    @Test(expected = IllegalArgumentException.class)
    public void unknownMaterialIsRejected() throws SQLException {
        inventory.receive("RM-MISSING", 10);
    }

    @Test
    public void belowReorderLevelUsesAvailableStock() throws SQLException {
        // RM-BOLT: 80 on hand <= 100. RM-PAINT: 150 on hand, 50 reserved -> 100 available (at level).
        // RM-STEEL: 500 on hand, 300 reserved -> 200 available, above level.
        inventory.reserve("RM-PAINT", 50, "PO-1");
        inventory.reserve("RM-STEEL", 300, "PO-1");

        List<String> below = ids(inventory.belowReorderLevel());
        assertEquals(2, below.size());
        assertEquals("RM-BOLT", below.get(0));
        assertEquals("RM-PAINT", below.get(1));

        inventory.reserve("RM-STEEL", 100, "PO-2");
        assertEquals(3, inventory.belowReorderLevel().size());
    }

    @Test
    public void changesStayUncommittedUntilTheCallerCommits() throws SQLException {
        inventory.receive("RM-STEEL", 10);
        inventory.reserve("RM-STEEL", 20, "PO-1");
        inventory.release("RM-STEEL", 5, "PO-1");
        inventory.issue("RM-STEEL", 15, "PO-1");
        assertEquals(4, movementCount());

        conn.rollback();

        Material m = stock("RM-STEEL");
        assertEquals(500, m.getQuantityOnHand());
        assertEquals(0, m.getQuantityReserved());
        assertEquals(0, movementCount());
    }
}
