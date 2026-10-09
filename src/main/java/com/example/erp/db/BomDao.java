package com.example.erp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.erp.model.BomLine;

/**
 * SQL for {@code bill_of_materials}. Runs in the caller's transaction and never commits or
 * rolls back.
 */
public class BomDao {

    private static final String SELECT =
            "SELECT product_id, material_id, qty_per_unit FROM bill_of_materials ";

    private final Connection conn;

    public BomDao(Connection conn) {
        this.conn = conn;
    }

    public void insert(BomLine line) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO bill_of_materials (product_id, material_id, qty_per_unit) VALUES (?, ?, ?)")) {
            ps.setString(1, line.getProductId());
            ps.setString(2, line.getMaterialId());
            ps.setBigDecimal(3, line.getQtyPerUnit());
            ps.executeUpdate();
        }
    }

    /** BOM lines of one product ordered by material id; empty when the product has none. */
    public List<BomLine> findByProduct(String productId) throws SQLException {
        List<BomLine> lines = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(SELECT + "WHERE product_id = ? ORDER BY material_id")) {
            ps.setString(1, productId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    lines.add(map(rs));
                }
            }
        }
        return lines;
    }

    /** All BOM lines grouped by product id. */
    public Map<String, List<BomLine>> findAll() throws SQLException {
        Map<String, List<BomLine>> all = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(SELECT + "ORDER BY product_id, material_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                BomLine line = map(rs);
                List<BomLine> lines = all.get(line.getProductId());
                if (lines == null) {
                    lines = new ArrayList<>();
                    all.put(line.getProductId(), lines);
                }
                lines.add(line);
            }
        }
        return all;
    }

    private static BomLine map(ResultSet rs) throws SQLException {
        return new BomLine(rs.getString("product_id"), rs.getString("material_id"),
                rs.getBigDecimal("qty_per_unit"));
    }
}
