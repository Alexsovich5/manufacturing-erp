package com.example.erp.report;

import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Date;

import com.example.erp.db.MaterialDao;
import com.example.erp.db.OrderDao;
import com.example.erp.db.ScheduleDao;
import com.example.erp.quality.ComplianceReport;
import com.example.erp.quality.QualityControl;

/**
 * Collects the KPI summary: orders by status, scheduled machine hours inside a window,
 * materials at or below reorder level, and the overall quality pass rate with the number
 * of orders under the quality threshold and of completed orders without any check.
 *
 * <p>Only reads; runs in the caller's transaction and never commits or rolls back.
 */
public class KpiService {

    private final OrderDao orders;
    private final ScheduleDao schedule;
    private final MaterialDao materials;
    private final QualityControl quality;
    private final BigDecimal threshold;

    public KpiService(Connection conn, BigDecimal threshold) {
        this.orders = new OrderDao(conn);
        this.schedule = new ScheduleDao(conn);
        this.materials = new MaterialDao(conn);
        this.quality = new QualityControl(conn, threshold);
        this.threshold = threshold;
    }

    /**
     * Snapshot of the current data; machine hours count only the part of each schedule
     * entry inside {@code [from, to)}.
     *
     * @throws IllegalArgumentException when {@code to} is before {@code from}
     */
    public KpiSnapshot snapshot(Date from, Date to) throws SQLException {
        if (from == null || to == null || to.before(from)) {
            throw new IllegalArgumentException("Invalid KPI window: " + from + " to " + to);
        }
        ComplianceReport compliance = quality.complianceReport();
        return new KpiSnapshot(from, to,
                orders.countByStatus(),
                schedule.hoursByMachine(from, to),
                materials.belowReorderLevel(),
                compliance.getOverallPassRate(),
                compliance.getOrdersChecked(),
                compliance.getNonCompliant().size(),
                compliance.getCompletedWithoutChecks().size(),
                threshold);
    }
}
