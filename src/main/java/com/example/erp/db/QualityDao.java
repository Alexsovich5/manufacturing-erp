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

import com.example.erp.model.QualityCheck;

/**
 * SQL for {@code quality_checks}. Runs in the caller's transaction and never commits or
 * rolls back.
 */
public class QualityDao {

    private static final String COUNT_COLUMNS =
            "SUM(CASE WHEN result = 'PASS' THEN 1 ELSE 0 END), "
            + "SUM(CASE WHEN result = 'FAIL' THEN 1 ELSE 0 END)";

    /** Number of passing and failing checks. */
    public static final class Counts {
        private final int passed;
        private final int failed;

        public Counts(int passed, int failed) {
            this.passed = passed;
            this.failed = failed;
        }

        public int getPassed() {
            return passed;
        }

        public int getFailed() {
            return failed;
        }

        public int getTotal() {
            return passed + failed;
        }
    }

    private final Connection conn;

    public QualityDao(Connection conn) {
        this.conn = conn;
    }

    /** Stores a check under the next {@code seq_quality_check} value and returns that id. */
    public long insert(QualityCheck check) throws SQLException {
        long id = Sequences.next(conn, "seq_quality_check");
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO quality_checks (check_id, order_id, inspector_id, check_type, result, "
                + "defects_found, notes) VALUES (?, ?, ?, ?, ?, ?, ?)")) {
            ps.setLong(1, id);
            ps.setString(2, check.getOrderId());
            ps.setString(3, check.getInspectorId());
            ps.setString(4, check.getCheckType());
            ps.setString(5, check.getResult());
            ps.setInt(6, check.getDefectsFound());
            ps.setString(7, check.getNotes());
            ps.executeUpdate();
        }
        return id;
    }

    /** Checks of one order in id order. */
    public List<QualityCheck> findByOrder(String orderId) throws SQLException {
        List<QualityCheck> checks = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT check_id, order_id, inspector_id, check_type, result, defects_found, notes, checked_at "
                + "FROM quality_checks WHERE order_id = ? ORDER BY check_id")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    QualityCheck c = new QualityCheck();
                    c.setCheckId(rs.getLong("check_id"));
                    c.setOrderId(rs.getString("order_id"));
                    c.setInspectorId(rs.getString("inspector_id"));
                    c.setCheckType(rs.getString("check_type"));
                    c.setResult(rs.getString("result"));
                    c.setDefectsFound(rs.getInt("defects_found"));
                    c.setNotes(rs.getString("notes"));
                    Timestamp checked = rs.getTimestamp("checked_at");
                    c.setCheckedAt(checked == null ? null : new Date(checked.getTime()));
                    checks.add(c);
                }
            }
        }
        return checks;
    }

    /** Pass and fail counts of one order; both zero when it has no checks. */
    public Counts countsFor(String orderId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT " + COUNT_COLUMNS + " FROM quality_checks WHERE order_id = ?")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return new Counts(rs.getInt(1), rs.getInt(2));
            }
        }
    }

    /** Pass and fail counts per order, ordered by order id; orders without checks are absent. */
    public Map<String, Counts> countsByOrder() throws SQLException {
        Map<String, Counts> counts = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT order_id, " + COUNT_COLUMNS + " FROM quality_checks "
                + "GROUP BY order_id ORDER BY order_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                counts.put(rs.getString(1), new Counts(rs.getInt(2), rs.getInt(3)));
            }
        }
        return counts;
    }
}
