package com.example.erp.db;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

import com.example.erp.model.ScheduleEntry;

/**
 * SQL for {@code production_schedule}. Runs in the caller's transaction and never commits
 * or rolls back.
 */
public class ScheduleDao {

    private static final String INSERT_SQL =
            "INSERT INTO production_schedule (schedule_id, order_id, machine_id, start_time, end_time, status) "
            + "VALUES (?, ?, ?, ?, ?, ?)";

    private static final BigDecimal MILLIS_PER_HOUR = BigDecimal.valueOf(3600000L);

    private final Connection conn;

    public ScheduleDao(Connection conn) {
        this.conn = conn;
    }

    /**
     * Inserts the entries in one JDBC batch. Each row's id is read from {@code seq_schedule}
     * before the batch is built; the ids are returned in the order of {@code entries}.
     */
    public List<Long> insertBatch(List<ScheduleEntry> entries) throws SQLException {
        List<Long> ids = new ArrayList<>();
        if (entries.isEmpty()) {
            return ids;
        }
        for (int i = 0; i < entries.size(); i++) {
            ids.add(Sequences.next(conn, "seq_schedule"));
        }
        try (PreparedStatement ps = conn.prepareStatement(INSERT_SQL)) {
            for (int i = 0; i < entries.size(); i++) {
                ScheduleEntry e = entries.get(i);
                ps.setLong(1, ids.get(i));
                ps.setString(2, e.getOrderId());
                ps.setString(3, e.getMachineId());
                ps.setTimestamp(4, new Timestamp(e.getStartTime().getTime()));
                ps.setTimestamp(5, new Timestamp(e.getEndTime().getTime()));
                ps.setString(6, e.getStatus());
                ps.addBatch();
            }
            ps.executeBatch();
        }
        return ids;
    }

    /**
     * Scheduled hours per machine inside {@code [from, to)}, ordered by machine id. Entries
     * that cross a window edge count only their part inside the window; hours have two
     * decimals (HALF_UP). Machines with no time in the window are absent.
     */
    public Map<String, BigDecimal> hoursByMachine(Date from, Date to) throws SQLException {
        Map<String, Long> millis = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT machine_id, start_time, end_time FROM production_schedule "
                + "WHERE start_time < ? AND end_time > ? ORDER BY machine_id, start_time")) {
            ps.setTimestamp(1, new Timestamp(to.getTime()));
            ps.setTimestamp(2, new Timestamp(from.getTime()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    long start = Math.max(rs.getTimestamp(2).getTime(), from.getTime());
                    long end = Math.min(rs.getTimestamp(3).getTime(), to.getTime());
                    Long previous = millis.get(rs.getString(1));
                    millis.put(rs.getString(1), (previous == null ? 0L : previous) + (end - start));
                }
            }
        }
        Map<String, BigDecimal> hours = new LinkedHashMap<>();
        for (Map.Entry<String, Long> e : millis.entrySet()) {
            hours.put(e.getKey(), BigDecimal.valueOf(e.getValue()).divide(MILLIS_PER_HOUR, 2, RoundingMode.HALF_UP));
        }
        return hours;
    }

    /** Schedule rows of one order, in start-time order; empty when it has none. */
    public List<ScheduleEntry> findByOrder(String orderId) throws SQLException {
        List<ScheduleEntry> entries = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT order_id, machine_id, start_time, end_time, status FROM production_schedule "
                + "WHERE order_id = ? ORDER BY start_time, schedule_id")) {
            ps.setString(1, orderId);
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    ScheduleEntry e = new ScheduleEntry();
                    e.setOrderId(rs.getString("order_id"));
                    e.setMachineId(rs.getString("machine_id"));
                    e.setStartTime(new Date(rs.getTimestamp("start_time").getTime()));
                    e.setEndTime(new Date(rs.getTimestamp("end_time").getTime()));
                    e.setStatus(rs.getString("status"));
                    entries.add(e);
                }
            }
        }
        return entries;
    }

    /**
     * Number of schedule rows on {@code machineId}, other than those of {@code orderId},
     * that overlap {@code [from, to)}.
     */
    public int countOverlapping(String machineId, String orderId, Date from, Date to) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT COUNT(*) FROM production_schedule WHERE machine_id = ? AND order_id <> ? "
                + "AND start_time < ? AND end_time > ?")) {
            ps.setString(1, machineId);
            ps.setString(2, orderId);
            ps.setTimestamp(3, new Timestamp(to.getTime()));
            ps.setTimestamp(4, new Timestamp(from.getTime()));
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getInt(1);
            }
        }
    }

    /** Sets the end time of the order's schedule rows; returns the number of rows changed. */
    public int updateEndTime(String orderId, Date endTime) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "UPDATE production_schedule SET end_time = ? WHERE order_id = ?")) {
            ps.setTimestamp(1, new Timestamp(endTime.getTime()));
            ps.setString(2, orderId);
            return ps.executeUpdate();
        }
    }

    /** Deletes the order's schedule rows; returns the number of rows deleted. */
    public int deleteByOrder(String orderId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "DELETE FROM production_schedule WHERE order_id = ?")) {
            ps.setString(1, orderId);
            return ps.executeUpdate();
        }
    }

    /** Latest scheduled end time per machine, ordered by machine id; unscheduled machines are absent. */
    public Map<String, Date> latestEndByMachine() throws SQLException {
        Map<String, Date> latest = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT machine_id, MAX(end_time) FROM production_schedule "
                + "GROUP BY machine_id ORDER BY machine_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                latest.put(rs.getString(1), new Date(rs.getTimestamp(2).getTime()));
            }
        }
        return latest;
    }
}
