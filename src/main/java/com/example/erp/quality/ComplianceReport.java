package com.example.erp.quality;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Result of a compliance check: the orders whose pass rate is below the threshold, the
 * completed orders that were never inspected, the number of orders that have any checks,
 * and the pass rate over all checks. A completed order without checks is not compliant:
 * missing inspections are reported, never counted as passed.
 */
public final class ComplianceReport {

    /** Inspection totals and pass rate of one order. */
    public static final class OrderQuality {
        private final String orderId;
        private final int passed;
        private final int failed;
        private final BigDecimal passRate;

        public OrderQuality(String orderId, int passed, int failed, BigDecimal passRate) {
            this.orderId = orderId;
            this.passed = passed;
            this.failed = failed;
            this.passRate = passRate;
        }

        public String getOrderId() {
            return orderId;
        }

        public int getPassed() {
            return passed;
        }

        public int getFailed() {
            return failed;
        }

        public BigDecimal getPassRate() {
            return passRate;
        }
    }

    private final BigDecimal threshold;
    private final int ordersChecked;
    private final BigDecimal overallPassRate;
    private final List<OrderQuality> nonCompliant;
    private final List<String> completedWithoutChecks;

    public ComplianceReport(BigDecimal threshold, int ordersChecked, BigDecimal overallPassRate,
            List<OrderQuality> nonCompliant, List<String> completedWithoutChecks) {
        this.threshold = threshold;
        this.ordersChecked = ordersChecked;
        this.overallPassRate = overallPassRate;
        this.nonCompliant = Collections.unmodifiableList(new ArrayList<>(nonCompliant));
        this.completedWithoutChecks = Collections.unmodifiableList(new ArrayList<>(completedWithoutChecks));
    }

    public BigDecimal getThreshold() {
        return threshold;
    }

    /** Orders with at least one check. */
    public int getOrdersChecked() {
        return ordersChecked;
    }

    /** Passing checks as a percentage of all checks, or {@code null} when there are none. */
    public BigDecimal getOverallPassRate() {
        return overallPassRate;
    }

    /** Orders below the threshold, ordered by order id. */
    public List<OrderQuality> getNonCompliant() {
        return nonCompliant;
    }

    /** COMPLETED orders that have no quality check, ordered by order id. */
    public List<String> getCompletedWithoutChecks() {
        return completedWithoutChecks;
    }

    /** True only when no order is below the threshold and every completed order was inspected. */
    public boolean isCompliant() {
        return nonCompliant.isEmpty() && completedWithoutChecks.isEmpty();
    }
}
