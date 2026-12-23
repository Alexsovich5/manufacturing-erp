package com.example.erp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.erp.model.ProductionOrder;

/**
 * SQL for {@code production_orders}. Runs in the caller's transaction and never commits
 * or rolls back.
 */
public class OrderDao {

    private static final String SELECT_COLUMNS =
            "SELECT o.order_id, o.product_id, o.plant, o.quantity, o.confirmed_qty, o.priority, "
            + "o.status, o.due_date, o.source, r.machine_type "
            + "FROM production_orders o LEFT JOIN product_routing r ON r.product_id = o.product_id "
            + "AND r.step_no = (SELECT MIN(f.step_no) FROM product_routing f WHERE f.product_id = o.product_id) ";

    private static final String UPDATE_SQL =
            "UPDATE production_orders SET product_id = ?, plant = ?, quantity = ?, confirmed_qty = ?, "
            + "priority = ?, status = ?, due_date = ?, source = ?, updated_at = SYSTIMESTAMP "
            + "WHERE order_id = ?";

    private static final String INSERT_SQL =
            "INSERT INTO production_orders (product_id, plant, quantity, confirmed_qty, priority, "
            + "status, due_date, source, order_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)";

    private final Connection conn;

    public OrderDao(Connection conn) {
        this.conn = conn;
    }

    /** OPEN orders whose due date lies in {@code [from, to]}, with their routed machine type. */
    public List<ProductionOrder> findOpenDueBetween(Date from, Date to) throws SQLException {
        String sql = SELECT_COLUMNS
                + "WHERE o.status = 'OPEN' AND o.due_date BETWEEN ? AND ? ORDER BY o.order_id";
        List<ProductionOrder> orders = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setDate(1, new java.sql.Date(from.getTime()));
            ps.setDate(2, new java.sql.Date(to.getTime()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    orders.add(map(rs));
                }
            }
        }
        return orders;
    }

    /** The order with this id, or {@code null}. */
    public ProductionOrder findById(String orderId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT_COLUMNS + "WHERE o.order_id = ?")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    /**
     * Updates the row with the order's id and inserts it when no row was updated.
     * Uses plain UPDATE/INSERT because Oracle's MERGE syntax is not accepted by H2 in
     * Oracle mode and H2's MERGE ... KEY is not valid Oracle.
     */
    public void upsert(ProductionOrder order) throws SQLException {
        int updated;
        try (PreparedStatement ps = conn.prepareStatement(UPDATE_SQL)) {
            bind(ps, order);
            updated = ps.executeUpdate();
        }
        if (updated == 0) {
            try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
                bind(ps, order);
                ps.executeUpdate();
            }
        }
    }

    /** Sets the status of one order; returns the number of rows changed (0 or 1). */
    public int updateStatus(String orderId, String status) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE production_orders SET status = ?, updated_at = SYSTIMESTAMP WHERE order_id = ?")) {
            ps.setString(1, status);
            ps.setString(2, orderId);
            return ps.executeUpdate();
        }
    }

    /** Ids of COMPLETED orders that have no quality check, in id order. */
    public List<String> findCompletedWithoutChecks() throws SQLException {
        List<String> ids = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT o.order_id FROM production_orders o WHERE o.status = 'COMPLETED' "
                + "AND NOT EXISTS (SELECT 1 FROM quality_checks q WHERE q.order_id = o.order_id) "
                + "ORDER BY o.order_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                ids.add(rs.getString(1));
            }
        }
        return ids;
    }

    /** Number of orders per status, ordered by status; statuses with no orders are absent. */
    public Map<String, Integer> countByStatus() throws SQLException {
        Map<String, Integer> counts = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT status, COUNT(*) FROM production_orders GROUP BY status ORDER BY status");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                counts.put(rs.getString(1), rs.getInt(2));
            }
        }
        return counts;
    }

    private static void bind(PreparedStatement ps, ProductionOrder o) throws SQLException {
        ps.setString(1, o.getProductId());
        ps.setString(2, o.getPlant());
        ps.setInt(3, o.getQuantity());
        ps.setInt(4, o.getConfirmedQty());
        ps.setInt(5, o.getPriority());
        ps.setString(6, o.getStatus());
        ps.setDate(7, o.getDueDate() == null ? null : new java.sql.Date(o.getDueDate().getTime()));
        ps.setString(8, o.getSource());
        ps.setString(9, o.getOrderId());
    }

    private static ProductionOrder map(ResultSet rs) throws SQLException {
        ProductionOrder o = new ProductionOrder();
        o.setOrderId(rs.getString("order_id"));
        o.setProductId(rs.getString("product_id"));
        o.setPlant(rs.getString("plant"));
        o.setQuantity(rs.getInt("quantity"));
        o.setConfirmedQty(rs.getInt("confirmed_qty"));
        o.setPriority(rs.getInt("priority"));
        o.setStatus(rs.getString("status"));
        java.sql.Date due = rs.getDate("due_date");
        o.setDueDate(due == null ? null : new Date(due.getTime()));
        o.setSource(rs.getString("source"));
        o.setRequiredMachineType(rs.getString("machine_type"));
        return o;
    }
}
