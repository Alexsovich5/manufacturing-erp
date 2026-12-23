package com.example.erp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.erp.model.Routing;

/**
 * SQL for {@code product_routing}, one row per routing step. Runs in the caller's
 * transaction and never commits or rolls back.
 */
public class RoutingDao {

    private static final String SELECT =
            "SELECT product_id, step_no, machine_type, setup_minutes, minutes_per_unit FROM product_routing ";

    private final Connection conn;

    public RoutingDao(Connection conn) {
        this.conn = conn;
    }

    public void insert(Routing r) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO product_routing (product_id, step_no, machine_type, setup_minutes, minutes_per_unit) "
                + "VALUES (?, ?, ?, ?, ?)")) {
            ps.setString(1, r.getProductId());
            ps.setInt(2, r.getStepNo());
            ps.setString(3, r.getMachineType());
            ps.setBigDecimal(4, r.getSetupMinutes());
            ps.setBigDecimal(5, r.getMinutesPerUnit());
            ps.executeUpdate();
        }
    }

    /** The routing steps of a product in step order; empty when it has none. */
    public List<Routing> findSteps(String productId) throws SQLException {
        List<Routing> steps = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(SELECT + "WHERE product_id = ? ORDER BY step_no")) {
            ps.setString(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    steps.add(map(rs));
                }
            }
        }
        return steps;
    }

    /** All routing steps keyed by product id, products in id order, steps in step order. */
    public Map<String, List<Routing>> findAll() throws SQLException {
        Map<String, List<Routing>> all = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(SELECT + "ORDER BY product_id, step_no");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Routing r = map(rs);
                List<Routing> steps = all.get(r.getProductId());
                if (steps == null) {
                    steps = new ArrayList<>();
                    all.put(r.getProductId(), steps);
                }
                steps.add(r);
            }
        }
        return all;
    }

    private static Routing map(ResultSet rs) throws SQLException {
        return new Routing(rs.getString("product_id"), rs.getInt("step_no"), rs.getString("machine_type"),
                rs.getBigDecimal("setup_minutes"), rs.getBigDecimal("minutes_per_unit"));
    }
}
