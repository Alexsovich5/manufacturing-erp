package com.example.erp.sap;

import java.util.Date;
import java.util.List;

/**
 * Supplies SAP production orders (AUFK header joined with AFKO order data).
 */
public interface SapOrderSource {

    /**
     * Orders of {@code plant} whose scheduled start (GSTRP) lies in {@code [from, to]},
     * both days inclusive, ordered by order number.
     */
    List<SapProductionOrder> fetchOrders(String plant, Date from, Date to);
}
