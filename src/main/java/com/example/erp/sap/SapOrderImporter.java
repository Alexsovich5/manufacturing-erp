package com.example.erp.sap;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Date;
import java.util.Map;

import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.inventory.InventoryManager;
import com.example.erp.model.ProductionOrder;

/**
 * Copies SAP production orders into {@code production_orders} with source SAP.
 * Runs in the caller's transaction and never commits or rolls back.
 */
public class SapOrderImporter {

    static final int DEFAULT_PRIORITY = 5;
    private static final String OPEN = "OPEN";
    private static final String SCHEDULED = "SCHEDULED";
    private static final String COMPLETED = "COMPLETED";

    private final OrderDao orders;
    private final MaterialDao materials;
    private final InventoryManager inventory;
    private final SapOrderSource source;

    public SapOrderImporter(Connection conn, SapOrderSource source) {
        this.orders = new OrderDao(conn);
        this.materials = new MaterialDao(conn);
        this.inventory = new InventoryManager(conn);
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
     * <p>When SAP reports an order COMPLETED (CNF or TECO), any stock still reserved for it
     * in the local ledger is released back to available stock: SAP closes the order's
     * component reservations at that point, and nothing local would ever consume or release
     * them otherwise. Stock already issued to the order is not touched.
     *
     * @return the number of orders upserted
     */
    public int importOrders(String plant, Date from, Date to) throws SQLException {
        int n = 0;
        for (SapProductionOrder sap : source.fetchOrders(plant, from, to)) {
            ProductionOrder order = toLocal(sap);
            ProductionOrder existing = orders.findById(order.getOrderId());
            if (existing != null) {
                order.setPriority(existing.getPriority());
                if (SCHEDULED.equals(existing.getStatus()) && OPEN.equals(order.getStatus())) {
                    order.setStatus(SCHEDULED);
                }
            }
            orders.upsert(order);
            if (existing != null && COMPLETED.equals(order.getStatus())) {
                releaseOutstanding(order.getOrderId());
            }
            n++;
        }
        return n;
    }

    private void releaseOutstanding(String orderId) throws SQLException {
        for (Map.Entry<String, Integer> held : materials.outstandingReservations(orderId).entrySet()) {
            inventory.release(held.getKey(), held.getValue(), orderId);
        }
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
