package com.example.erp.sap;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import com.example.erp.db.OrderDao;
import com.example.erp.model.ProductionOrder;
import com.example.erp.schedule.ScheduleResizer;

/**
 * Copies SAP production orders into {@code production_orders} with source SAP.
 * Runs in the caller's transaction and never commits or rolls back.
 */
public class SapOrderImporter {

    static final int DEFAULT_PRIORITY = 5;
    private static final String OPEN = "OPEN";
    private static final String SCHEDULED = "SCHEDULED";

    private final OrderDao orders;
    private final ScheduleResizer resizer;
    private final SapOrderSource source;
    private final List<String> resized = new ArrayList<>();
    private final List<String> unscheduled = new ArrayList<>();

    public SapOrderImporter(Connection conn, SapOrderSource source) {
        this.orders = new OrderDao(conn);
        this.resizer = new ScheduleResizer(conn);
        this.source = source;
    }

    /**
     * Upserts every order of {@code plant} with scheduled start in {@code [from, to]}.
     * Status is mapped with {@link SapStatus}, the due date is the scheduled finish.
     *
     * <p>Planning data owned locally survives a re-import: an existing order keeps its
     * priority, and an order already SCHEDULED stays SCHEDULED while SAP still reports it
     * as OPEN, so the scheduler does not book and reserve materials for it a second time.
     *
     * <p>When SAP changes the quantity or material of an order that stays SCHEDULED, its
     * schedule row and material reservations are brought in line with the new values by
     * {@link ScheduleResizer}: resized in place when the slot and stock allow it, otherwise
     * released and the order returned to OPEN for the next scheduling run. The ids of those
     * orders are available from {@link #getResized()} and {@link #getUnscheduled()} until
     * the next call.
     *
     * @return the number of orders upserted
     */
    public int importOrders(String plant, Date from, Date to) throws SQLException {
        resized.clear();
        unscheduled.clear();
        int n = 0;
        for (SapProductionOrder sap : source.fetchOrders(plant, from, to)) {
            ProductionOrder order = toLocal(sap);
            ProductionOrder existing = orders.findById(order.getOrderId());
            boolean replan = false;
            if (existing != null) {
                order.setPriority(existing.getPriority());
                if (SCHEDULED.equals(existing.getStatus()) && OPEN.equals(order.getStatus())) {
                    order.setStatus(SCHEDULED);
                    replan = existing.getQuantity() != order.getQuantity()
                            || !existing.getProductId().equals(order.getProductId());
                }
            }
            orders.upsert(order);
            if (replan) {
                ScheduleResizer.Outcome outcome =
                        resizer.resize(order.getOrderId(), order.getProductId(), order.getQuantity());
                (outcome == ScheduleResizer.Outcome.RESIZED ? resized : unscheduled).add(order.getOrderId());
            }
            n++;
        }
        return n;
    }

    /** Ids of SCHEDULED orders whose slot and reservations the last import resized in place. */
    public List<String> getResized() {
        return Collections.unmodifiableList(new ArrayList<>(resized));
    }

    /**
     * Ids of orders the last import returned to OPEN, with their reservations released and
     * schedule rows deleted, because their changed quantity or material could not be
     * resized in place.
     */
    public List<String> getUnscheduled() {
        return Collections.unmodifiableList(new ArrayList<>(unscheduled));
    }

    static ProductionOrder toLocal(SapProductionOrder sap) {
        ProductionOrder o = new ProductionOrder();
        o.setOrderId(sap.getOrderNumber());
        o.setProductId(sap.getMaterial());
        o.setPlant(sap.getPlant());
        o.setQuantity(sap.getOrderQuantity());
        o.setConfirmedQty(sap.getConfirmedYield());
        o.setPriority(DEFAULT_PRIORITY);
        o.setStatus(SapStatus.toLocal(sap.getSystemStatus()));
        o.setDueDate(sap.getScheduledFinish());
        o.setSource("SAP");
        return o;
    }
}
