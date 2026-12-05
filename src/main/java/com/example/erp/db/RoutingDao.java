package com.example.erp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.LinkedHashMap;
import java.util.Map;

import com.example.erp.model.Routing;

/**
 * SQL for {@code product_routing}. Runs in the caller's transaction and never commits or
 * rolls back.
 */
public class RoutingDao {

    private static final String SELECT =
            "SELECT product_id, machine_type, minutes_per_unit, bom_required FROM product_routing ";

    private final Connection conn;

    public RoutingDao(Connection conn) {
        this.conn = conn;
    }

    public void insert(Routing r) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO product_routing (product_id, machine_type, minutes_per_unit, bom_required) "
                + "VALUES (?, ?, ?, ?)")) {
            ps.setString(1, r.getProductId());
            ps.setString(2, r.getMachineType());
            ps.setBigDecimal(3, r.getMinutesPerUnit());
            ps.setString(4, r.isBomRequired() ? "Y" : "N");
            ps.executeUpdate();
        }
    }

    /** The routing for a product, or {@code null}. */
    public Routing find(String productId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(SELECT + "WHERE product_id = ?")) {
            ps.setString(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                return rs.next() ? map(rs) : null;
            }
        }
    }

    /** All routings keyed by product id. */
    public Map<String, Routing> findAll() throws SQLException {
        Map<String, Routing> all = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(SELECT + "ORDER BY product_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Routing r = map(rs);
                all.put(r.getProductId(), r);
            }
        }
        return all;
    }

    private static Routing map(ResultSet rs) throws SQLException {
        return new Routing(rs.getString("product_id"), rs.getString("machine_type"),
                rs.getBigDecimal("minutes_per_unit"), !"N".equals(rs.getString("bom_required")));
    }
}
