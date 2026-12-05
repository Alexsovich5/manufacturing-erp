package com.example.erp.db;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;

import com.example.erp.model.Machine;

/**
 * SQL for {@code machines}. Runs in the caller's transaction and never commits or rolls back.
 */
public class MachineDao {

    private final Connection conn;

    public MachineDao(Connection conn) {
        this.conn = conn;
    }

    public void insert(Machine m) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO machines (machine_id, machine_type, capacity_per_hour, status) VALUES (?, ?, ?, ?)")) {
            ps.setString(1, m.getMachineId());
            ps.setString(2, m.getType());
            ps.setInt(3, m.getCapacityPerHour());
            ps.setString(4, m.getStatus());
            ps.executeUpdate();
        }
    }

    /** The machine with this id, or {@code null}. */
    public Machine find(String machineId) throws SQLException {
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT machine_id, machine_type, capacity_per_hour, status FROM machines "
                + "WHERE machine_id = ?")) {
            ps.setString(1, machineId);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return null;
                }
                Machine m = new Machine();
                m.setMachineId(rs.getString("machine_id"));
                m.setType(rs.getString("machine_type"));
                m.setCapacityPerHour(rs.getInt("capacity_per_hour"));
                m.setStatus(rs.getString("status"));
                return m;
            }
        }
    }

    /** Machines with status OPERATIONAL, ordered by id. */
    public List<Machine> findOperational() throws SQLException {
        List<Machine> machines = new ArrayList<>();
        try (PreparedStatement ps = conn.prepareStatement(
                "SELECT machine_id, machine_type, capacity_per_hour, status FROM machines "
                + "WHERE status = 'OPERATIONAL' ORDER BY machine_id");
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                Machine m = new Machine();
                m.setMachineId(rs.getString("machine_id"));
                m.setType(rs.getString("machine_type"));
                m.setCapacityPerHour(rs.getInt("capacity_per_hour"));
                m.setStatus(rs.getString("status"));
                machines.add(m);
            }
        }
        return machines;
    }
}
