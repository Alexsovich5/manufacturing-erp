package com.example.erp.report;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import com.example.erp.sap.SapProductionOrder;

/**
 * Java port of the ABAP report {@code abap/Z_PRODUCTION_REPORT.abap}.
 *
 * <p>{@link #summarise} reproduces the {@code display_report} form: total orders, orders
 * with confirmed yield above zero, and the completion efficiency in percent (two decimals,
 * HALF_UP; zero when there are no orders). {@link #format} lays the result out as the
 * ABAP {@code WRITE} statements do, with the order listing starting at the 1-based
 * columns 1/20/40/55/70/85. Dates are written as {@code dd.MM.yyyy}, the SAP default user
 * date format. When there are no orders the report prints the ABAP information message
 * instead of totals.
 */
public class ProductionReport {

    static final String NO_ORDERS_MESSAGE = "No production orders found";

    /** 1-based ABAP {@code WRITE} column positions of the order listing. */
    private static final int[] COLUMNS = {1, 20, 40, 55, 70, 85};
    private static final int DATE_WIDTH = 10;
    private static final int LINE_WIDTH = COLUMNS[COLUMNS.length - 1] - 1 + DATE_WIDTH;
    private static final String NL = "\n";

    private final String sapSystem;
    private final String sapClient;

    public ProductionReport(String sapSystem, String sapClient) {
        this.sapSystem = sapSystem;
        this.sapClient = sapClient;
    }

    /** Totals of one report run. */
    public static class Summary {
        private final List<SapProductionOrder> orders;
        private final int totalOrders;
        private final int completed;
        private final BigDecimal efficiency;

        Summary(List<SapProductionOrder> orders, int completed, BigDecimal efficiency) {
            this.orders = Collections.unmodifiableList(new ArrayList<>(orders));
            this.totalOrders = orders.size();
            this.completed = completed;
            this.efficiency = efficiency;
        }

        public List<SapProductionOrder> getOrders() {
            return orders;
        }

        public int getTotalOrders() {
            return totalOrders;
        }

        public int getCompleted() {
            return completed;
        }

        /** Completed orders as a percentage of all orders, two decimals. */
        public BigDecimal getEfficiency() {
            return efficiency;
        }
    }

    public Summary summarise(List<SapProductionOrder> orders) {
        int completed = 0;
        for (SapProductionOrder o : orders) {
            if (o.getConfirmedYield() > 0) {
                completed++;
            }
        }
        BigDecimal efficiency = BigDecimal.ZERO.setScale(2);
        if (!orders.isEmpty()) {
            efficiency = BigDecimal.valueOf(completed * 100L)
                    .divide(BigDecimal.valueOf(orders.size()), 2, RoundingMode.HALF_UP);
        }
        return new Summary(orders, completed, efficiency);
    }

    public String format(Summary s) {
        StringBuilder out = new StringBuilder();
        out.append("Production Report").append(NL);
        out.append("SAP system ").append(sapSystem).append(", client ").append(sapClient)
                .append(" (simulated)").append(NL);

        if (s.getTotalOrders() == 0) {
            out.append(NO_ORDERS_MESSAGE).append(NL);
            return out.toString();
        }

        String uline = repeat('-', LINE_WIDTH);
        out.append(repeat('=', 42)).append(NL);
        out.append(uline).append(NL);
        out.append("Total Orders: ").append(s.getTotalOrders()).append(NL);
        out.append("Completed: ").append(s.getCompleted()).append(NL);
        out.append("Efficiency: ").append(s.getEfficiency().toPlainString()).append(" %").append(NL);
        out.append(uline).append(NL);

        out.append(row("Order", "Material", "Quantity", "Yield", "Start", "Finish")).append(NL);
        out.append(uline).append(NL);

        SimpleDateFormat dats = new SimpleDateFormat("dd.MM.yyyy");
        for (SapProductionOrder o : s.getOrders()) {
            out.append(row(o.getOrderNumber(), o.getMaterial(),
                    String.valueOf(o.getOrderQuantity()), String.valueOf(o.getConfirmedYield()),
                    date(dats, o.getScheduledStart()), date(dats, o.getScheduledFinish())))
                    .append(NL);
        }
        return out.toString();
    }

    /** Places each value at its column; a value that overruns the next column pushes it right by one space. */
    private static String row(String... values) {
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < values.length; i++) {
            int start = COLUMNS[i] - 1;
            if (i > 0 && line.length() >= start) {
                line.append(' ');
            }
            while (line.length() < start) {
                line.append(' ');
            }
            line.append(values[i] == null ? "" : values[i]);
        }
        return line.toString();
    }

    private static String date(SimpleDateFormat f, Date d) {
        return d == null ? "" : f.format(d);
    }

    private static String repeat(char c, int n) {
        StringBuilder b = new StringBuilder(n);
        for (int i = 0; i < n; i++) {
            b.append(c);
        }
        return b.toString();
    }
}
