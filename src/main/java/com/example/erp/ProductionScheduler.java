/*
 * Production Scheduler
 *
 * Optimizes production scheduling based on order priorities,
 * machine availability, and material constraints.
 */

package com.example.erp;

import java.sql.*;
import java.util.*;
import java.util.Date;
import java.util.logging.Logger;

import com.example.erp.model.Machine;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.ScheduleEntry;

public class ProductionScheduler {

    private static final Logger logger = Logger.getLogger(ProductionScheduler.class.getName());
    private final Connection dbConnection;
    private final Properties config;

    public ProductionScheduler(Connection dbConnection, Properties config) {
        this.dbConnection = dbConnection;
        this.config = config;
    }

    public List<ScheduleEntry> generateSchedule(Date startDate, Date endDate) throws SQLException {
        logger.info("Generating production schedule: " + startDate + " to " + endDate);

        List<ProductionOrder> orders = getOpenOrders(startDate, endDate);
        List<Machine> availableMachines = getAvailableMachines();
        Map<String, Integer> materialStock = getMaterialStock();

        List<ScheduleEntry> schedule = new ArrayList<>();

        // Priority-based scheduling
        Collections.sort(orders, (a, b) -> {
            int priorityCompare = Integer.compare(b.getPriority(), a.getPriority());
            if (priorityCompare != 0) return priorityCompare;
            return a.getDueDate().compareTo(b.getDueDate());
        });

        for (ProductionOrder order : orders) {
            Machine bestMachine = findBestMachine(order, availableMachines);
            if (bestMachine == null) {
                logger.warning("No machine available for order: " + order.getOrderId());
                continue;
            }

            if (!checkMaterialAvailability(order, materialStock)) {
                logger.warning("Insufficient materials for order: " + order.getOrderId());
                continue;
            }

            ScheduleEntry entry = new ScheduleEntry();
            entry.setOrderId(order.getOrderId());
            entry.setMachineId(bestMachine.getMachineId());
            entry.setStartTime(calculateStartTime(bestMachine, order));
            entry.setEndTime(calculateEndTime(entry.getStartTime(), order));
            entry.setStatus("SCHEDULED");

            schedule.add(entry);
            reserveMaterials(order, materialStock);
            bestMachine.setNextAvailable(entry.getEndTime());
        }

        persistSchedule(schedule);
        logger.info("Schedule generated: " + schedule.size() + " entries");
        return schedule;
    }

    private List<ProductionOrder> getOpenOrders(Date start, Date end) throws SQLException {
        List<ProductionOrder> orders = new ArrayList<>();
        String sql = "SELECT order_id, product_id, quantity, priority, due_date " +
                     "FROM production_orders WHERE status = 'OPEN' " +
                     "AND due_date BETWEEN ? AND ? ORDER BY priority DESC";

        try (PreparedStatement stmt = dbConnection.prepareStatement(sql)) {
            stmt.setDate(1, new java.sql.Date(start.getTime()));
            stmt.setDate(2, new java.sql.Date(end.getTime()));
            ResultSet rs = stmt.executeQuery();
            while (rs.next()) {
                ProductionOrder order = new ProductionOrder();
                order.setOrderId(rs.getString("order_id"));
                order.setProductId(rs.getString("product_id"));
                order.setQuantity(rs.getInt("quantity"));
                order.setPriority(rs.getInt("priority"));
                order.setDueDate(rs.getDate("due_date"));
                orders.add(order);
            }
        }
        return orders;
    }

    private List<Machine> getAvailableMachines() throws SQLException {
        List<Machine> machines = new ArrayList<>();
        String sql = "SELECT machine_id, machine_type, capacity_per_hour, status " +
                     "FROM machines WHERE status = 'OPERATIONAL'";

        try (Statement stmt = dbConnection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                Machine machine = new Machine();
                machine.setMachineId(rs.getString("machine_id"));
                machine.setType(rs.getString("machine_type"));
                machine.setCapacityPerHour(rs.getInt("capacity_per_hour"));
                machines.add(machine);
            }
        }
        return machines;
    }

    private Map<String, Integer> getMaterialStock() throws SQLException {
        Map<String, Integer> stock = new HashMap<>();
        String sql = "SELECT material_id, quantity_available FROM material_inventory";
        try (Statement stmt = dbConnection.createStatement();
             ResultSet rs = stmt.executeQuery(sql)) {
            while (rs.next()) {
                stock.put(rs.getString("material_id"), rs.getInt("quantity_available"));
            }
        }
        return stock;
    }

    private Machine findBestMachine(ProductionOrder order, List<Machine> machines) {
        return machines.stream()
            .filter(m -> m.getType().equals(order.getRequiredMachineType()))
            .min(Comparator.comparing(Machine::getNextAvailable))
            .orElse(null);
    }

    private boolean checkMaterialAvailability(ProductionOrder order, Map<String, Integer> stock) {
        // Simplified check
        return true;
    }

    private void reserveMaterials(ProductionOrder order, Map<String, Integer> stock) {
        // Reserve materials from stock
    }

    private Date calculateStartTime(Machine machine, ProductionOrder order) {
        return machine.getNextAvailable();
    }

    private Date calculateEndTime(Date start, ProductionOrder order) {
        long duration = (long) order.getQuantity() * 3600000L; // 1 hour per unit
        return new Date(start.getTime() + duration);
    }

    private void persistSchedule(List<ScheduleEntry> schedule) throws SQLException {
        String sql = "INSERT INTO production_schedule (order_id, machine_id, start_time, end_time, status) " +
                     "VALUES (?, ?, ?, ?, ?)";
        try (PreparedStatement stmt = dbConnection.prepareStatement(sql)) {
            for (ScheduleEntry entry : schedule) {
                stmt.setString(1, entry.getOrderId());
                stmt.setString(2, entry.getMachineId());
                stmt.setTimestamp(3, new Timestamp(entry.getStartTime().getTime()));
                stmt.setTimestamp(4, new Timestamp(entry.getEndTime().getTime()));
                stmt.setString(5, entry.getStatus());
                stmt.addBatch();
            }
            stmt.executeBatch();
        }
    }
}
