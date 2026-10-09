/*
 * Production Scheduler
 *
 * Optimizes production scheduling based on order priorities,
 * machine availability, and material constraints.
 */

package com.example.erp.schedule;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.example.erp.config.AppConfig;
import com.example.erp.db.BomDao;
import com.example.erp.db.MachineDao;
import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.RoutingDao;
import com.example.erp.db.ScheduleDao;
import com.example.erp.inventory.InventoryManager;
import com.example.erp.model.Machine;
import com.example.erp.model.Material;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.ScheduleEntry;

/**
 * Loads OPEN orders due in the horizon together with machines, routings, bills of
 * materials and available stock, lets {@link SchedulePlanner} place them, then reserves
 * the planned materials, inserts the schedule rows and marks the placed orders SCHEDULED.
 *
 * <p>All of that happens in one transaction on the given connection (autocommit off): it
 * is committed once at the end and rolled back on any exception. A machine already holding
 * schedule rows becomes free at the end of its latest one, so a re-run queues new work
 * behind existing runs; orders already SCHEDULED are not loaded again.
 */
public class ProductionScheduler {

    static final String SCHEDULED = "SCHEDULED";

    private static final Logger logger = Logger.getLogger(ProductionScheduler.class.getName());
    private final Connection dbConnection;
    private final AppConfig config;
    private final ScheduleDao scheduleDao;
    private final SchedulePlanner planner = new SchedulePlanner();

    public ProductionScheduler(Connection dbConnection, AppConfig config) {
        this(dbConnection, config, new ScheduleDao(dbConnection));
    }

    /** Lets tests substitute the schedule DAO, e.g. one that fails mid-transaction. */
    ProductionScheduler(Connection dbConnection, AppConfig config, ScheduleDao scheduleDao) {
        this.dbConnection = dbConnection;
        this.config = config;
        this.scheduleDao = scheduleDao;
    }

    public ScheduleResult generateSchedule(Date startDate, Date endDate) throws SQLException {
        logger.info("Generating production schedule: " + startDate + " to " + endDate);
        try {
            ScheduleResult result = schedule(startDate, endDate);
            dbConnection.commit();
            logger.info("Schedule generated: " + result.getScheduled().size() + " entries");
            return result;
        } catch (SQLException | RuntimeException e) {
            rollbackQuietly(e);
            throw e;
        }
    }

    private ScheduleResult schedule(Date startDate, Date endDate) throws SQLException {
        List<ProductionOrder> orders = new OrderDao(dbConnection).findOpenDueBetween(startDate, endDate);
        List<Machine> availableMachines = getAvailableMachines();
        Map<String, Integer> materialStock = getMaterialStock();

        List<PlannedEntry> plan = planner.plan(orders, availableMachines,
                new RoutingDao(dbConnection).findAll(), new BomDao(dbConnection).findAll(),
                materialStock, startDate);

        List<ScheduleEntry> schedule = new ArrayList<>();
        Map<String, SkipReason> skipped = new LinkedHashMap<>();
        InventoryManager inventory = new InventoryManager(dbConnection);
        for (PlannedEntry planned : plan) {
            if (!planned.isScheduled()) {
                logger.warning(describe(planned.getSkipReason()) + " for order: " + planned.getOrderId());
                skipped.put(planned.getOrderId(), planned.getSkipReason());
                continue;
            }
            reserveMaterials(inventory, planned);

            ScheduleEntry entry = new ScheduleEntry();
            entry.setOrderId(planned.getOrderId());
            entry.setMachineId(planned.getMachineId());
            entry.setStartTime(planned.getStartTime());
            entry.setEndTime(planned.getEndTime());
            entry.setStatus(SCHEDULED);
            schedule.add(entry);
        }

        scheduleDao.insertBatch(schedule);
        OrderDao orderDao = new OrderDao(dbConnection);
        for (ScheduleEntry entry : schedule) {
            orderDao.updateStatus(entry.getOrderId(), SCHEDULED);
        }
        return new ScheduleResult(schedule, skipped);
    }

    private List<Machine> getAvailableMachines() throws SQLException {
        List<Machine> machines = new MachineDao(dbConnection).findOperational();
        Map<String, Date> busyUntil = scheduleDao.latestEndByMachine();
        for (Machine machine : machines) {
            Date until = busyUntil.get(machine.getMachineId());
            if (until != null) {
                machine.setNextAvailable(until);
            }
        }
        return machines;
    }

    private Map<String, Integer> getMaterialStock() throws SQLException {
        Map<String, Integer> stock = new HashMap<>();
        for (Material m : new MaterialDao(dbConnection).findAll()) {
            stock.put(m.getMaterialId(), m.getAvailable());
        }
        return stock;
    }

    private static void reserveMaterials(InventoryManager inventory, PlannedEntry planned) throws SQLException {
        for (Map.Entry<String, Integer> need : planned.getMaterialNeeds().entrySet()) {
            if (need.getValue() > 0) {
                inventory.reserve(need.getKey(), need.getValue(), planned.getOrderId());
            }
        }
    }

    private static String describe(SkipReason reason) {
        switch (reason) {
            case NO_MACHINE:
                return "No machine available";
            case NO_ROUTING:
                return "No routing";
            case INSUFFICIENT_MATERIAL:
                return "Insufficient materials";
            default:
                return reason.name();
        }
    }

    private void rollbackQuietly(Exception cause) {
        try {
            dbConnection.rollback();
        } catch (SQLException rollbackFailure) {
            cause.addSuppressed(rollbackFailure);
            logger.log(Level.SEVERE, "Rollback of production schedule failed", rollbackFailure);
        }
    }
}
