package com.example.erp.schedule;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

import com.example.erp.db.BomDao;
import com.example.erp.db.MachineDao;
import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.RoutingDao;
import com.example.erp.db.ScheduleDao;
import com.example.erp.inventory.InventoryManager;
import com.example.erp.model.BomLine;
import com.example.erp.model.Machine;
import com.example.erp.model.Routing;
import com.example.erp.model.ScheduleEntry;

/**
 * Brings the schedule row and material reservations of an already SCHEDULED order in line
 * with a new product or quantity, using the same rules as {@link SchedulePlanner}.
 *
 * <p>The order keeps its slot when that is possible: it has exactly one schedule row, its
 * product still has a routing to the machine type of that row's machine and a bill of
 * materials (or is declared material-free), the stock available covers any extra material,
 * and a longer run does not overlap the next run on the same machine. The run then keeps its
 * start time and gets a new end time, reservations that are no longer needed are released
 * and extra ones are reserved, each through {@link InventoryManager} so the ledger records
 * them.
 *
 * <p>Otherwise the order is unscheduled: every reservation it still holds is released, its
 * schedule rows are deleted and it goes back to OPEN, so the next {@code schedule} run plans
 * it from scratch and reports a skip reason if it cannot be placed. Either way no
 * reservation is left behind for the old quantity.
 *
 * <p>Runs in the caller's transaction and never commits or rolls back.
 */
public class ScheduleResizer {

    /** What happened to the order. */
    public enum Outcome {
        /** Same slot start, new end time and reservations for the new quantity. */
        RESIZED,
        /** Reservations released, schedule rows deleted, status back to OPEN. */
        UNSCHEDULED
    }

    static final String OPEN = "OPEN";

    private final ScheduleDao schedule;
    private final RoutingDao routings;
    private final BomDao bom;
    private final MachineDao machines;
    private final MaterialDao materials;
    private final OrderDao orders;
    private final InventoryManager inventory;

    public ScheduleResizer(Connection conn) {
        this.schedule = new ScheduleDao(conn);
        this.routings = new RoutingDao(conn);
        this.bom = new BomDao(conn);
        this.machines = new MachineDao(conn);
        this.materials = new MaterialDao(conn);
        this.orders = new OrderDao(conn);
        this.inventory = new InventoryManager(conn);
    }

    /**
     * Resizes or unschedules the SCHEDULED order {@code orderId}, which now makes
     * {@code quantity} units of {@code productId}.
     *
     * @throws IllegalArgumentException for a negative quantity or BOM quantity per unit, as
     *         the planner does
     */
    public Outcome resize(String orderId, String productId, int quantity) throws SQLException {
        if (quantity < 0) {
            throw new IllegalArgumentException("Order " + orderId
                    + " has a negative quantity: " + quantity);
        }
        if (tryResizeInPlace(orderId, productId, quantity)) {
            return Outcome.RESIZED;
        }
        unschedule(orderId);
        return Outcome.UNSCHEDULED;
    }

    private boolean tryResizeInPlace(String orderId, String productId, int quantity) throws SQLException {
        List<ScheduleEntry> entries = schedule.findByOrder(orderId);
        if (entries.size() != 1) {
            return false;
        }
        ScheduleEntry entry = entries.get(0);
        Routing routing = routings.find(productId);
        if (routing == null) {
            return false;
        }
        Machine machine = machines.find(entry.getMachineId());
        if (machine == null || !routing.getMachineType().equals(machine.getType())) {
            return false;
        }
        List<BomLine> lines = bom.findByProduct(productId);
        if (SchedulePlanner.missingBom(routing, lines)) {
            return false;
        }
        Map<String, Integer> needs = SchedulePlanner.materialNeeds(quantity, lines);
        if (needs == null) {
            return false;
        }

        Map<String, Integer> delta = reservationDelta(orderId, needs);
        for (Map.Entry<String, Integer> d : delta.entrySet()) {
            if (d.getValue() > 0 && d.getValue() > inventory.available(d.getKey())) {
                return false;
            }
        }

        Date start = entry.getStartTime();
        Date end = new Date(start.getTime() + SchedulePlanner.runMillis(routing, quantity));
        if (end.after(entry.getEndTime())
                && schedule.countOverlapping(machine.getMachineId(), orderId, start, end) > 0) {
            return false;
        }

        for (Map.Entry<String, Integer> d : delta.entrySet()) {
            if (d.getValue() < 0) {
                inventory.release(d.getKey(), -d.getValue(), orderId);
            }
        }
        for (Map.Entry<String, Integer> d : delta.entrySet()) {
            if (d.getValue() > 0) {
                inventory.reserve(d.getKey(), d.getValue(), orderId);
            }
        }
        schedule.updateEndTime(orderId, end);
        return true;
    }

    /**
     * Change in reservation per material, new need minus what the ledger still holds for the
     * order, over the materials of the new BOM and every material the order ever moved;
     * materials with no change are absent.
     */
    private Map<String, Integer> reservationDelta(String orderId, Map<String, Integer> needs) throws SQLException {
        TreeSet<String> ids = new TreeSet<>(needs.keySet());
        ids.addAll(materials.materialsMovedFor(orderId));
        Map<String, Integer> delta = new LinkedHashMap<>();
        for (String id : ids) {
            Integer need = needs.get(id);
            int change = (need == null ? 0 : need) - materials.reservedFor(id, orderId);
            if (change != 0) {
                delta.put(id, change);
            }
        }
        return delta;
    }

    private void unschedule(String orderId) throws SQLException {
        for (String id : materials.materialsMovedFor(orderId)) {
            int held = materials.reservedFor(id, orderId);
            if (held > 0) {
                inventory.release(id, held, orderId);
            }
        }
        schedule.deleteByOrder(orderId);
        orders.updateStatus(orderId, OPEN);
    }
}
