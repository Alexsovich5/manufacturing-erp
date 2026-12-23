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

import com.example.erp.model.Downtime;
import com.example.erp.model.ShiftWindow;

/**
 * SQL for the machine calendars: {@code machine_shifts} and {@code machine_downtime}.
 * Runs in the caller's transaction and never commits or rolls back.
 */
public class CalendarDao {

    private final Connection conn;

    public CalendarDao(Connection conn) {
        this.conn = conn;
    }

    public void insertShift(ShiftWindow s) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO machine_shifts (machine_id, day_of_week, start_minute, end_minute) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, s.getMachineId());
            ps.setInt(2, s.getDayOfWeek());
            ps.setInt(3, s.getStartMinute());
            ps.setInt(4, s.getEndMinute());
            ps.executeUpdate();
        }
    }

    /** Inserts a downtime window with an id from {@code seq_downtime} and returns that id. */
    public long insertDowntime(Downtime d) throws SQLException {
        long id = Sequences.next(conn, "seq_downtime");
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO machine_downtime (downtime_id, machine_id, start_time, end_time, reason) "
                + "VALUES (?, ?, ?, ?, ?)")) {
            ps.setLong(1, id);
            ps.setString(2, d.getMachineId());
            ps.setTimestamp(3, new Timestamp(d.getStartTime().getTime()));
            ps.setTimestamp(4, new Timestamp(d.getEndTime().getTime()));
            ps.setString(5, d.getReason());
            ps.executeUpdate();
        }
        return id;
    }

    /** Shift windows keyed by machine id; machines without shifts are absent. */
    public Map<String, List<ShiftWindow>> findShifts() throws SQLException {
        Map<String, List<ShiftWindow>> shifts = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT machine_id, day_of_week, start_minute, end_minute FROM machine_shifts "
                + "ORDER BY machine_id, day_of_week, start_minute");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                ShiftWindow s = new ShiftWindow(rs.getString(1), rs.getInt(2), rs.getInt(3), rs.getInt(4));
                listFor(shifts, s.getMachineId()).add(s);
            }
        }
        return shifts;
    }

    /**
     * Downtime windows that end after {@code from}, keyed by machine id; machines without
     * such windows are absent.
     */
    public Map<String, List<Downtime>> findDowntimeEndingAfter(Date from) throws SQLException {
        Map<String, List<Downtime>> downtime = new LinkedHashMap<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT machine_id, start_time, end_time, reason FROM machine_downtime "
                + "WHERE end_time > ? ORDER BY machine_id, start_time")) {
            ps.setTimestamp(1, new Timestamp(from.getTime()));
            try (ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    Downtime d = new Downtime(rs.getString(1), new Date(rs.getTimestamp(2).getTime()),
                            new Date(rs.getTimestamp(3).getTime()), rs.getString(4));
                    listFor(downtime, d.getMachineId()).add(d);
                }
            }
        }
        return downtime;
    }

    private static <T> List<T> listFor(Map<String, List<T>> map, String key) {
        List<T> list = map.get(key);
        if (list == null) {
            list = new ArrayList<>();
            map.put(key, list);
        }
        return list;
    }
}
