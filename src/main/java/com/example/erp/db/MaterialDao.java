package com.example.erp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.erp.model.InventoryMovement;
import com.example.erp.model.Material;

/**
 * SQL for {@code material_inventory} and {@code inventory_movements}. Runs in the
 * caller's transaction and never commits or rolls back.
 */
public class MaterialDao {

    private static final String SELECT =
            "SELECT material_id, material_name, quantity_available, quantity_reserved, reorder_level, "
            + "unit_of_measure, warehouse_location FROM material_inventory ";

    private final Connection conn;

    public MaterialDao(Connection conn) {
        this.conn = conn;
    }

    public void insert(Material m) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO material_inventory (material_id, material_name, quantity_available, "
                + "quantity_reserved, reorder_level, unit_of_measure, warehouse_location) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, m.getMaterialId());
            ps.setString(2, m.getMaterialName());
            ps.setInt(3, m.getQuantityOnHand());
            ps.setInt(4, m.getQuantityReserved());
            ps.setInt(5, m.getReorderLevel());
            ps.setString(6, m.getUnitOfMeasure());
            ps.setString(7, m.getWarehouseLocation());
            ps.executeUpdate();
        }
    }

    /** The material with this id, or {@code null}. */
    public Material find(String materialId) throws SQLException {
        return findOne(SELECT + "WHERE material_id = ?", materialId);
    }

    /**
     * Like {@link #find} but locks the row ({@code SELECT ... FOR UPDATE}) until the
     * caller's transaction ends, so a read-check-update of stock is not interleaved.
     */
    public Material findForUpdate(String materialId) throws SQLException {
        return findOne(SELECT + "WHERE material_id = ? FOR UPDATE", materialId);
    }

    /** All materials ordered by id. */
    public List<Material> findAll() throws SQLException {
        return list(SELECT + "ORDER BY material_id");
    }

    /** Materials whose available stock (on-hand minus reserved) is at or below reorder level. */
    public List<Material> belowReorderLevel() throws SQLException {
        return list(SELECT + "WHERE quantity_available - quantity_reserved <= reorder_level "
                + "ORDER BY material_id");
    }

    /** Sets on-hand and reserved quantities; returns the number of rows changed (0 or 1). */
    public int updateStock(String materialId, int onHand, int reserved) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE material_inventory SET quantity_available = ?, quantity_reserved = ? "
                + "WHERE material_id = ?")) {
            ps.setInt(1, onHand);
            ps.setInt(2, reserved);
            ps.setString(3, materialId);
            return ps.executeUpdate();
        }
    }

    /** Stores a movement under the next {@code seq_movement} value and returns that id. */
    public long insertMovement(InventoryMovement move) throws SQLException {
        long id = Sequences.next(conn, "seq_movement");
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO inventory_movements (movement_id, material_id, movement_type, quantity, order_id) "
                + "VALUES (?, ?, ?, ?, ?)")) {
            ps.setLong(1, id);
            ps.setString(2, move.getMaterialId());
            ps.setString(3, move.getMovementType());
            ps.setInt(4, move.getQuantity());
            ps.setString(5, move.getOrderId());
            ps.executeUpdate();
        }
        return id;
    }

    /** Movements of one material in ledger (id) order. */
    public List<InventoryMovement> findMovements(String materialId) throws SQLException {
        List<InventoryMovement> moves = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT movement_id, material_id, movement_type, quantity, order_id, created_at "
                + "FROM inventory_movements WHERE material_id = ? ORDER BY movement_id")) {
            ps.setString(1, materialId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Timestamp created = rs.getTimestamp("created_at");
                    moves.add(new InventoryMovement(rs.getLong("movement_id"), rs.getString("material_id"),
                            rs.getString("movement_type"), rs.getInt("quantity"), rs.getString("order_id"),
                            created == null ? null : new Date(created.getTime())));
                }
            }
        }
        return moves;
    }

    /**
     * Quantity of a material still reserved for one order according to the ledger,
     * replayed in id order: reservations add, releases and issues subtract, and the
     * balance never drops below zero (an issue larger than the reservation consumes it
     * fully and takes the rest from free stock).
     */
    public int reservedFor(String materialId, String orderId) throws SQLException {
        int balance = 0;
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT movement_type, quantity FROM inventory_movements "
                + "WHERE material_id = ? AND order_id = ? "
                + "AND movement_type IN ('RESERVE', 'RELEASE', 'ISSUE') ORDER BY movement_id")) {
            ps.setString(1, materialId);
            ps.setString(2, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    int qty = rs.getInt("quantity");
                    balance = InventoryMovement.RESERVE.equals(rs.getString("movement_type"))
                            ? balance + qty : Math.max(0, balance - qty);
                }
            }
        }
        return balance;
    }

    /**
     * Stock still reserved for one order, per material, by material id: the
     * {@link #reservedFor} balance of every material the order has movements for.
     * Materials with nothing left reserved are absent.
     */
    public Map<String, Integer> outstandingReservations(String orderId) throws SQLException {
        Map<String, Integer> outstanding = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT DISTINCT material_id FROM inventory_movements "
                + "WHERE order_id = ? AND movement_type = 'RESERVE' ORDER BY material_id")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                List<String> ids = new ArrayList<>();
                while (rs.next()) {
                    ids.add(rs.getString(1));
                }
                for (String materialId : ids) {
                    int balance = reservedFor(materialId, orderId);
                    if (balance > 0) {
                        outstanding.put(materialId, balance);
                    }
                }
            }
        }
        return outstanding;
    }

    private Material findOne(String sql, String materialId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, materialId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    private List<Material> list(String sql) throws SQLException {
        List<Material> result = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                result.add(map(rs));
            }
        }
        return result;
    }

    private static Material map(ResultSet rs) throws SQLException {
        Material m = new Material();
        m.setMaterialId(rs.getString("material_id"));
        m.setMaterialName(rs.getString("material_name"));
        m.setQuantityOnHand(rs.getInt("quantity_available"));
        m.setQuantityReserved(rs.getInt("quantity_reserved"));
        m.setReorderLevel(rs.getInt("reorder_level"));
        m.setUnitOfMeasure(rs.getString("unit_of_measure"));
        m.setWarehouseLocation(rs.getString("warehouse_location"));
        return m;
    }
}
