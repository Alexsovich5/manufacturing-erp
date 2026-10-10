package com.example.erp.quality;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.example.erp.db.OrderDao;
import com.example.erp.db.QualityDao;
import com.example.erp.model.QualityCheck;

/**
 * Records inspections and computes pass rates. A pass rate is passing checks as a
 * percentage of all checks, with two decimals (HALF_UP). An order whose rate is strictly
 * below the threshold is non-compliant; an order without checks has no rate. COMPLETED
 * orders without checks are listed separately in the compliance report and make it
 * non-compliant.
 *
 * <p>Runs in the caller's transaction and never commits or rolls back.
 */
public class QualityControl {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private final BigDecimal threshold;
    private final OrderDao orders;
    private final QualityDao checks;

    public QualityControl(Connection conn, BigDecimal threshold) {
        if (threshold == null) {
            throw new IllegalArgumentException("Quality threshold is required");
        }
        this.threshold = threshold;
        this.orders = new OrderDao(conn);
        this.checks = new QualityDao(conn);
    }

    /**
     * Validates and stores an inspection, returning its id.
     *
     * @throws IllegalArgumentException when the result is not PASS or FAIL, the defect
     *         count is negative or the order does not exist; nothing is written then
     */
    public long record(QualityCheck check) throws SQLException {
        if (check == null) {
            throw new IllegalArgumentException("Quality check is required");
        }
        String result = check.getResult();
        if (!QualityCheck.PASS.equals(result) && !QualityCheck.FAIL.equals(result)) {
            throw new IllegalArgumentException("Result must be PASS or FAIL, got: " + result);
        }
        if (check.getDefectsFound() < 0) {
            throw new IllegalArgumentException("Defects found must not be negative: " + check.getDefectsFound());
        }
        if (check.getOrderId() == null || orders.findById(check.getOrderId()) == null) {
            throw new IllegalArgumentException("Unknown order: " + check.getOrderId());
        }
        return checks.insert(check);
    }

    /** Pass rate of one order, or {@code null} when it has no checks. */
    public BigDecimal passRate(String orderId) throws SQLException {
        QualityDao.Counts c = checks.countsFor(orderId);
        return rate(c.getPassed(), c.getTotal());
    }

    /** Pass rate over every check of every order, or {@code null} when there are none. */
    public BigDecimal overallPassRate() throws SQLException {
        return overall(checks.countsByOrder());
    }

    /** Orders below the threshold and completed orders never inspected, in order id order. */
    public ComplianceReport complianceReport() throws SQLException {
        Map<String, QualityDao.Counts> byOrder = checks.countsByOrder();
        List<ComplianceReport.OrderQuality> below = new ArrayList<>();
        for (Map.Entry<String, QualityDao.Counts> e : byOrder.entrySet()) {
            QualityDao.Counts c = e.getValue();
            BigDecimal rate = rate(c.getPassed(), c.getTotal());
            if (rate != null && rate.compareTo(threshold) < 0) {
                below.add(new ComplianceReport.OrderQuality(e.getKey(), c.getPassed(), c.getFailed(), rate));
            }
        }
        return new ComplianceReport(threshold, byOrder.size(), overall(byOrder), below,
                orders.findCompletedWithoutChecks());
    }

    private static BigDecimal overall(Map<String, QualityDao.Counts> byOrder) {
        int passed = 0;
        int total = 0;
        for (QualityDao.Counts c : byOrder.values()) {
            passed += c.getPassed();
            total += c.getTotal();
        }
        return rate(passed, total);
    }

    private static BigDecimal rate(int passed, int total) {
        if (total == 0) {
            return null;
        }
        return BigDecimal.valueOf(passed).multiply(HUNDRED)
                .divide(BigDecimal.valueOf(total), 2, RoundingMode.HALF_UP);
    }
}
