package com.example.erp.schedule;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.DateTimeException;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

import com.example.erp.config.AppConfig;
import com.example.erp.config.ConfigException;
import com.example.erp.db.BomDao;
import com.example.erp.db.CalendarDao;
import com.example.erp.db.MachineDao;
import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.RoutingDao;
import com.example.erp.db.ScheduleDao;
import com.example.erp.inventory.InventoryManager;
import com.example.erp.model.Downtime;
import com.example.erp.model.Machine;
import com.example.erp.model.Material;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.ScheduleEntry;
import com.example.erp.model.ShiftWindow;

/**
 * Loads OPEN orders due in the horizon together with machines, their shift and downtime
 * calendars, routing steps, bills of materials and available stock, lets
 * {@link SchedulePlanner} place them, then reserves the planned materials, inserts one
 * schedule row per setup or run segment and marks the placed orders SCHEDULED.
 *
 * <p>Configuration: {@code schedule.timezone} is the zone the shift windows are in
 * (default {@code UTC}); {@code schedule.max.days} is how many days after the horizon start
 * a step may end before the order is skipped as {@code NO_CAPACITY} (default 90).
 *
 * <p>All of that happens in one transaction on the given connection (autocommit off): it
 * is committed once at the end and rolled back on any exception. A machine already holding
 * schedule rows becomes free at the end of its latest one, so a re-run queues new work
 * behind existing runs, and its last product decides whether the next job needs a setup;
 * orders already SCHEDULED are not loaded again.
 */
public class ProductionScheduler {

    static final String SCHEDULED = "SCHEDULED";
    static final String TIMEZONE_KEY = "schedule.timezone";
    static final String MAX_DAYS_KEY = "schedule.max.days";

    private static final Logger logger = Logger.getLogger(ProductionScheduler.class.getName());
    private final Connection dbConnection;
    private final AppConfig config;
    private final ScheduleDao scheduleDao;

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
        ZoneId zone = zone();
        SchedulePlanner planner = planner();
        try {
            ScheduleResult result = schedule(planner, zone, startDate, endDate);
            dbConnection.commit();
            logger.info("Schedule generated: " + result.getScheduledOrders().size() + " orders in "
                    + result.getScheduled().size() + " segments");
            return result;
        } catch (SQLException | RuntimeException e) {
            rollbackQuietly(e);
            throw e;
        }
    }

    private ZoneId zone() {
        String id = config.get(TIMEZONE_KEY, "UTC");
        try {
            return ZoneId.of(id);
        } catch (DateTimeException e) {
            throw new ConfigException("Configuration key " + TIMEZONE_KEY + " is not a time zone: '" + id + "'", e);
        }
    }

    private SchedulePlanner planner() {
        int maxDays = config.getInt(MAX_DAYS_KEY, SchedulePlanner.DEFAULT_MAX_DAYS);
        if (maxDays < 1) {
            throw new ConfigException("Configuration key " + MAX_DAYS_KEY + " must be at least 1: " + maxDays);
        }
        return new SchedulePlanner(maxDays);
    }

    private ScheduleResult schedule(SchedulePlanner planner, ZoneId zone, Date startDate, Date endDate)
            throws SQLException {
        List<ProductionOrder> orders = new OrderDao(dbConnection).findOpenDueBetween(startDate, endDate);
        List<Machine> availableMachines = getAvailableMachines();
        Map<String, Integer> materialStock = getMaterialStock();

        List<PlannedEntry> plan = planner.plan(orders, availableMachines,
                new RoutingDao(dbConnection).findAll(), new BomDao(dbConnection).findAll(),
                materialStock, startDate, getCalendars(availableMachines, zone, startDate));

        List<ScheduleEntry> schedule = new ArrayList<>();
        Map<String, SkipReason> skipped = new LinkedHashMap<>();
        List<String> late = new ArrayList<>();
        InventoryManager inventory = new InventoryManager(dbConnection);
        for (PlannedEntry planned : plan) {
            if (!planned.isScheduled()) {
                logger.warning(describe(planned.getSkipReason()) + " for order: " + planned.getOrderId());
                skipped.put(planned.getOrderId(), planned.getSkipReason());
                continue;
            }
            reserveMaterials(inventory, planned);
            if (planned.isLate()) {
                logger.warning("Order finishes after its due date: " + planned.getOrderId());
                late.add(planned.getOrderId());
            }

            for (PlannedSegment segment : planned.getSegments()) {
                ScheduleEntry entry = new ScheduleEntry();
                entry.setOrderId(planned.getOrderId());
                entry.setMachineId(segment.getMachineId());
                entry.setStepNo(segment.getStepNo());
                entry.setSegmentType(segment.getType().name());
                entry.setStartTime(segment.getStartTime());
                entry.setEndTime(segment.getEndTime());
                entry.setStatus(SCHEDULED);
                schedule.add(entry);
            }
        }

        scheduleDao.insertBatch(schedule);
        ScheduleResult result = new ScheduleResult(schedule, skipped, late);
        OrderDao orderDao = new OrderDao(dbConnection);
        for (String orderId : result.getScheduledOrders()) {
            orderDao.updateStatus(orderId, SCHEDULED);
        }
        return result;
    }

    private List<Machine> getAvailableMachines() throws SQLException {
        List<Machine> machines = new MachineDao(dbConnection).findOperational();
        Map<String, Date> busyUntil = scheduleDao.latestEndByMachine();
        Map<String, String> lastProduct = scheduleDao.lastProductByMachine();
        for (Machine machine : machines) {
            Date until = busyUntil.get(machine.getMachineId());
            if (until != null) {
                machine.setNextAvailable(until);
            }
            machine.setLastProductId(lastProduct.get(machine.getMachineId()));
        }
        return machines;
    }

    /** A calendar for each machine that has shifts or downtime ending after the horizon start. */
    private Map<String, MachineCalendar> getCalendars(List<Machine> machines, ZoneId zone, Date startDate)
            throws SQLException {
        CalendarDao calendarDao = new CalendarDao(dbConnection);
        Map<String, List<ShiftWindow>> shifts = calendarDao.findShifts();
        Map<String, List<Downtime>> downtime = calendarDao.findDowntimeEndingAfter(startDate);
        Map<String, MachineCalendar> calendars = new HashMap<>();
        for (Machine machine : machines) {
            List<ShiftWindow> s = shifts.get(machine.getMachineId());
            List<Downtime> d = downtime.get(machine.getMachineId());
            if (s != null || d != null) {
                calendars.put(machine.getMachineId(), new MachineCalendar(
                        s == null ? Collections.<ShiftWindow>emptyList() : s,
                        d == null ? Collections.<Downtime>emptyList() : d, zone));
            }
        }
        return calendars;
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
            case NO_CAPACITY:
                return "No capacity within the planning limit";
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
