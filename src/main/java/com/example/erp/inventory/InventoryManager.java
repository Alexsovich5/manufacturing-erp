package com.example.erp.inventory;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;

import com.example.erp.db.MaterialDao;
import com.example.erp.model.InventoryMovement;
import com.example.erp.model.Material;

/**
 * Receives, issues, reserves and releases raw-material stock. Each change locks the
 * material row, validates the new quantities, updates them and writes one movement row.
 * Runs in the caller's transaction and never commits or rolls back.
 */
public class InventoryManager {

    private final MaterialDao materials;

    public InventoryManager(Connection conn) {
        this.materials = new MaterialDao(conn);
    }

    /** Adds received stock to on-hand; a total beyond the range of an {@code int} is rejected. */
    public void receive(String materialId, int qty) throws SQLException {
        requirePositive(qty);
        Material m = lock(materialId);
        long onHand = (long) m.getQuantityOnHand() + qty;
        if (onHand > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Cannot receive " + qty + " of " + materialId
                    + ": on-hand " + m.getQuantityOnHand() + " would exceed " + Integer.MAX_VALUE);
        }
        apply(m, (int) onHand, m.getQuantityReserved(),
                new InventoryMovement(materialId, InventoryMovement.RECEIPT, qty, null));
    }

    /**
     * Removes stock from on-hand. The part covered by the order's outstanding reservation
     * also lowers reserved stock; the rest must come from available stock.
     */
    public void issue(String materialId, int qty, String orderId) throws SQLException {
        requirePositive(qty);
        Material m = lock(materialId);
        int fromReservation = orderId == null ? 0
                : Math.min(qty, Math.min(materials.reservedFor(materialId, orderId), m.getQuantityReserved()));
        int fromFree = qty - fromReservation;
        if (fromFree > m.getAvailable()) {
            throw new InsufficientStockException("Cannot issue " + qty + " of " + materialId
                    + ": reserved for order " + fromReservation + ", available " + m.getAvailable());
        }
        apply(m, m.getQuantityOnHand() - qty, m.getQuantityReserved() - fromReservation,
                new InventoryMovement(materialId, InventoryMovement.ISSUE, qty, orderId));
    }

    /** Sets stock aside for an order; on-hand is unchanged, available drops. */
    public void reserve(String materialId, int qty, String orderId) throws SQLException {
        requirePositive(qty);
        Material m = lock(materialId);
        if (qty > m.getAvailable()) {
            throw new InsufficientStockException("Cannot reserve " + qty + " of " + materialId
                    + ": available " + m.getAvailable());
        }
        apply(m, m.getQuantityOnHand(), m.getQuantityReserved() + qty,
                new InventoryMovement(materialId, InventoryMovement.RESERVE, qty, orderId));
    }

    /** Returns stock reserved for an order to available stock. */
    public void release(String materialId, int qty, String orderId) throws SQLException {
        requirePositive(qty);
        Material m = lock(materialId);
        int reserved = orderId == null ? m.getQuantityReserved()
                : Math.min(materials.reservedFor(materialId, orderId), m.getQuantityReserved());
        if (qty > reserved) {
            throw new InsufficientStockException("Cannot release " + qty + " of " + materialId
                    + ": reserved " + reserved);
        }
        apply(m, m.getQuantityOnHand(), m.getQuantityReserved() - qty,
                new InventoryMovement(materialId, InventoryMovement.RELEASE, qty, orderId));
    }

    /** On-hand minus reserved. */
    public int available(String materialId) throws SQLException {
        Material m = materials.find(materialId);
        if (m == null) {
            throw unknown(materialId);
        }
        return m.getAvailable();
    }

    /** Materials whose available stock is at or below their reorder level, by id. */
    public List<Material> belowReorderLevel() throws SQLException {
        return materials.belowReorderLevel();
    }

    private Material lock(String materialId) throws SQLException {
        Material m = materials.findForUpdate(materialId);
        if (m == null) {
            throw unknown(materialId);
        }
        return m;
    }

    private void apply(Material m, int onHand, int reserved, InventoryMovement move) throws SQLException {
        if (onHand < 0 || reserved < 0 || reserved > onHand) {
            throw new InsufficientStockException("Stock of " + m.getMaterialId()
                    + " would become on-hand " + onHand + ", reserved " + reserved);
        }
        materials.updateStock(m.getMaterialId(), onHand, reserved);
        materials.insertMovement(move);
    }

    private static void requirePositive(int qty) {
        if (qty <= 0) {
            throw new InsufficientStockException("Quantity must be positive: " + qty);
        }
    }

    private static IllegalArgumentException unknown(String materialId) {
        return new IllegalArgumentException("Unknown material: " + materialId);
    }
}
