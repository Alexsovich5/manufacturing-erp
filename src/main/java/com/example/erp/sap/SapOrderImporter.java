package com.example.erp.sap;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.Date;

import com.example.erp.db.OrderDao;
import com.example.erp.model.ProductionOrder;

/**
 * Copies SAP production orders into {@code production_orders} with source SAP.
 * Runs in the caller's transaction and never commits or rolls back.
 */
public class SapOrderImporter {

    static final int DEFAULT_PRIORITY = 5;

    private final OrderDao orders;
    private final SapOrderSource source;

    public SapOrderImporter(Connection conn, SapOrderSource source) {
        this.orders = new OrderDao(conn);
        this.source = source;
    }

    /**
     * Upserts every order of {@code plant} with scheduled start in {@code [from, to]}.
     * Status is mapped with {@link SapStatus}, the due date is the scheduled finish.
     *
     * @return the number of orders upserted
     */
    public int importOrders(String plant, Date from, Date to) throws SQLException {
        int n = 0;
        for (SapProductionOrder sap : source.fetchOrders(plant, from, to)) {
            orders.upsert(toLocal(sap));
            n++;
        }
        return n;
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
