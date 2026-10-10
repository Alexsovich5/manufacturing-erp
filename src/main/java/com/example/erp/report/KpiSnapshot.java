package com.example.erp.report;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.erp.model.Material;

/**
 * The values of one KPI summary and their text and CSV renderings. A database without
 * quality checks has no pass rate: the text shows {@code n/a} and the CSV value is empty,
 * so a missing measurement is never shown as a number. Completed orders without any
 * check are counted separately.
 *
 * <p>The CSV has the fixed header {@link #CSV_HEADER} and one row per value, in the
 * sections {@code orders}, {@code machine_hours}, {@code below_reorder} (value is the
 * available quantity) and {@code quality}.
 */
public final class KpiSnapshot {

    public static final String CSV_HEADER = "section,key,value";

    private static final String NL = "\n";

    private final Date from;
    private final Date to;
    private final Map<String, Integer> ordersByStatus;
    private final Map<String, BigDecimal> machineHours;
    private final List<Material> belowReorder;
    private final BigDecimal overallPassRate;
    private final int ordersInspected;
    private final int nonCompliantOrders;
    private final int completedWithoutChecks;
    private final BigDecimal threshold;

    public KpiSnapshot(Date from, Date to, Map<String, Integer> ordersByStatus,
            Map<String, BigDecimal> machineHours, List<Material> belowReorder,
            BigDecimal overallPassRate, int ordersInspected, int nonCompliantOrders,
            int completedWithoutChecks, BigDecimal threshold) {
        this.from = new Date(from.getTime());
        this.to = new Date(to.getTime());
        this.ordersByStatus = Collections.unmodifiableMap(new LinkedHashMap<>(ordersByStatus));
        this.machineHours = Collections.unmodifiableMap(new LinkedHashMap<>(machineHours));
        this.belowReorder = Collections.unmodifiableList(new ArrayList<>(belowReorder));
        this.overallPassRate = overallPassRate;
        this.ordersInspected = ordersInspected;
        this.nonCompliantOrders = nonCompliantOrders;
        this.completedWithoutChecks = completedWithoutChecks;
        this.threshold = threshold;
    }

    public Date getFrom() {
        return new Date(from.getTime());
    }

    public Date getTo() {
        return new Date(to.getTime());
    }

    /** Order count per status, ordered by status; statuses without orders are absent. */
    public Map<String, Integer> getOrdersByStatus() {
        return ordersByStatus;
    }

    public int getTotalOrders() {
        int total = 0;
        for (Integer n : ordersByStatus.values()) {
            total += n;
        }
        return total;
    }

    /** Scheduled hours per machine inside the window, ordered by machine id. */
    public Map<String, BigDecimal> getMachineHours() {
        return machineHours;
    }

    /** Materials whose available stock is at or below reorder level, ordered by id. */
    public List<Material> getBelowReorder() {
        return belowReorder;
    }

    /** Passing checks as a percentage of all checks, two decimals; {@code null} without checks. */
    public BigDecimal getOverallPassRate() {
        return overallPassRate;
    }

    public int getOrdersInspected() {
        return ordersInspected;
    }

    public int getNonCompliantOrders() {
        return nonCompliantOrders;
    }

    /** COMPLETED orders that have no quality check. */
    public int getCompletedWithoutChecks() {
        return completedWithoutChecks;
    }

    public BigDecimal getThreshold() {
        return threshold;
    }

    public String toText() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd HH:mm");
        StringBuilder out = new StringBuilder();
        out.append("KPI Summary").append(NL);
        out.append("Window: ").append(f.format(from)).append(" to ").append(f.format(to)).append(NL);
        out.append(NL);

        out.append("Orders by status").append(NL);
        for (Map.Entry<String, Integer> e : ordersByStatus.entrySet()) {
            out.append(String.format("  %-12s %6d", e.getKey(), e.getValue())).append(NL);
        }
        out.append("  Total orders: ").append(getTotalOrders()).append(NL);
        out.append(NL);

        out.append("Scheduled machine hours").append(NL);
        if (machineHours.isEmpty()) {
            out.append("  none").append(NL);
        }
        for (Map.Entry<String, BigDecimal> e : machineHours.entrySet()) {
            out.append(String.format("  %-12s %8s h", e.getKey(), e.getValue().toPlainString())).append(NL);
        }
        out.append(NL);

        out.append("Materials at or below reorder level").append(NL);
        if (belowReorder.isEmpty()) {
            out.append("  none").append(NL);
        }
        for (Material m : belowReorder) {
            out.append(String.format("  %-12s available %d, reorder level %d",
                    m.getMaterialId(), m.getAvailable(), m.getReorderLevel())).append(NL);
        }
        out.append(NL);

        out.append("Quality").append(NL);
        out.append("  Overall pass rate: ")
                .append(overallPassRate == null ? "n/a (no checks recorded)" : overallPassRate.toPlainString() + " %")
                .append(NL);
        out.append("  Orders inspected: ").append(ordersInspected).append(NL);
        out.append("  Non-compliant orders: ").append(nonCompliantOrders)
                .append(" (threshold ").append(threshold.stripTrailingZeros().toPlainString()).append(" %)")
                .append(NL);
        out.append("  Completed orders without checks: ").append(completedWithoutChecks).append(NL);
        return out.toString();
    }

    public String toCsv() {
        StringBuilder out = new StringBuilder();
        out.append(CSV_HEADER).append(NL);
        for (Map.Entry<String, Integer> e : ordersByStatus.entrySet()) {
            row(out, "orders", e.getKey(), String.valueOf(e.getValue()));
        }
        row(out, "orders", "TOTAL", String.valueOf(getTotalOrders()));
        for (Map.Entry<String, BigDecimal> e : machineHours.entrySet()) {
            row(out, "machine_hours", e.getKey(), e.getValue().toPlainString());
        }
        for (Material m : belowReorder) {
            row(out, "below_reorder", m.getMaterialId(), String.valueOf(m.getAvailable()));
        }
        row(out, "quality", "overall_pass_rate", overallPassRate == null ? "" : overallPassRate.toPlainString());
        row(out, "quality", "orders_inspected", String.valueOf(ordersInspected));
        row(out, "quality", "non_compliant_orders", String.valueOf(nonCompliantOrders));
        row(out, "quality", "completed_without_checks", String.valueOf(completedWithoutChecks));
        return out.toString();
    }

    private static void row(StringBuilder out, String section, String key, String value) {
        out.append(csvField(section)).append(',').append(csvField(key)).append(',')
                .append(csvField(value)).append(NL);
    }

    /** RFC 4180 quoting: fields with a comma, quote or line break are quoted, quotes doubled. */
    static String csvField(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0
                && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }
}
