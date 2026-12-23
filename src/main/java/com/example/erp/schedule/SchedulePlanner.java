package com.example.erp.schedule;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.erp.model.BomLine;
import com.example.erp.model.Machine;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.Routing;
import com.example.erp.schedule.MachineCalendar.Booking;

/**
 * Greedy production planner with no database access.
 *
 * <p>Orders are taken by priority (highest first), then due date (earliest first), then
 * order id. An order is placed whole or not at all:
 * <ol>
 * <li>A product without routing steps is skipped as {@code NO_ROUTING}; a step whose
 * machine type has no operational machine as {@code NO_MACHINE}.</li>
 * <li>Every bill-of-materials line needs {@code ceil(quantity * qty_per_unit)} units; if
 * any line exceeds the remaining stock (or the range of an {@code int}) the order is
 * skipped as {@code INSUFFICIENT_MATERIAL}.</li>
 * <li>Steps are placed in step order. A step starts no earlier than the horizon start,
 * the end of the previous step and the end of the machine's latest booking. It runs for
 * {@code ceil(quantity * minutes_per_unit)} working minutes on the machine's
 * {@link MachineCalendar}, after {@code ceil(setup_minutes)} of setup when the machine
 * last ran a different product (or nothing). Of the operational machines of the step's
 * type, the one that finishes the step earliest wins; ties go to the lower machine id.</li>
 * <li>If some step cannot finish within {@code maxDays} days of the horizon start, the
 * order is skipped as {@code NO_CAPACITY} and nothing it tentatively booked is kept.</li>
 * </ol>
 * A placed order is late when its last step ends after the end of its due date (midnight
 * after it, in the JVM time zone the due date was read in). A negative order quantity,
 * quantity per unit, setup or run time is rejected with an {@link IllegalArgumentException}
 * instead of being planned.
 *
 * <p>Work is only appended after a machine's latest booking; earlier gaps are not
 * back-filled. The inputs are not modified: machine availability and stock are tracked in
 * working copies for the duration of one call.
 */
public class SchedulePlanner {

    /** Default for {@code schedule.max.days}. */
    public static final int DEFAULT_MAX_DAYS = 90;

    static final String OPERATIONAL = "OPERATIONAL";
    private static final long MILLIS_PER_DAY = 24L * 60 * 60000L;

    private static final Comparator<ProductionOrder> ORDER_SEQUENCE = new Comparator<ProductionOrder>() {
        @Override
        public int compare(ProductionOrder a, ProductionOrder b) {
            int byPriority = Integer.compare(b.getPriority(), a.getPriority());
            if (byPriority != 0) {
                return byPriority;
            }
            int byDue = compareDates(a.getDueDate(), b.getDueDate());
            if (byDue != 0) {
                return byDue;
            }
            return a.getOrderId().compareTo(b.getOrderId());
        }
    };

    private static final Comparator<Routing> STEP_ORDER = new Comparator<Routing>() {
        @Override
        public int compare(Routing a, Routing b) {
            return Integer.compare(a.getStepNo(), b.getStepNo());
        }
    };

    private final int maxDays;

    public SchedulePlanner() {
        this(DEFAULT_MAX_DAYS);
    }

    /** @param maxDays how many days after the horizon start a step may end, at least 1 */
    public SchedulePlanner(int maxDays) {
        if (maxDays < 1) {
            throw new IllegalArgumentException("schedule.max.days must be at least 1, was " + maxDays);
        }
        this.maxDays = maxDays;
    }

    /**
     * Plans single-step routings on machines that work around the clock: the behaviour from
     * before calendars, setups and multi-step routings existed.
     */
    public List<PlannedEntry> plan(List<ProductionOrder> orders, List<Machine> machines,
            Map<String, Routing> routings, Map<String, List<BomLine>> bom,
            Map<String, Integer> available, Date horizonStart) {
        Map<String, List<Routing>> steps = new HashMap<String, List<Routing>>();
        for (Map.Entry<String, Routing> r : routings.entrySet()) {
            steps.put(r.getKey(), Collections.singletonList(r.getValue()));
        }
        return plan(orders, machines, steps, bom, available, horizonStart,
                Collections.<String, MachineCalendar>emptyMap());
    }

    /**
     * @param routings routing steps per product id, in any order
     * @param calendars calendar per machine id; a machine without one works around the clock
     */
    public List<PlannedEntry> plan(List<ProductionOrder> orders, List<Machine> machines,
            Map<String, List<Routing>> routings, Map<String, List<BomLine>> bom,
            Map<String, Integer> available, Date horizonStart, Map<String, MachineCalendar> calendars) {
        List<ProductionOrder> sorted = new ArrayList<ProductionOrder>(orders);
        Collections.sort(sorted, ORDER_SEQUENCE);

        Map<String, Long> machineFree = new HashMap<String, Long>();
        Map<String, String> lastProduct = new HashMap<String, String>();
        for (Machine m : machines) {
            Date next = m.getNextAvailable();
            machineFree.put(m.getMachineId(), next == null ? 0L : next.getTime());
            lastProduct.put(m.getMachineId(), m.getLastProductId());
        }
        Map<String, Integer> stock = new HashMap<String, Integer>(available);
        long horizon = horizonStart.getTime();
        long limit = horizon + maxDays * MILLIS_PER_DAY;

        List<PlannedEntry> result = new ArrayList<PlannedEntry>();
        for (ProductionOrder order : sorted) {
            if (order.getQuantity() < 0) {
                throw new IllegalArgumentException("Order " + order.getOrderId()
                        + " has a negative quantity: " + order.getQuantity());
            }
            List<Routing> steps = steps(routings.get(order.getProductId()));
            if (steps.isEmpty()) {
                result.add(PlannedEntry.skipped(order.getOrderId(), SkipReason.NO_ROUTING));
                continue;
            }

            List<List<Machine>> candidates = new ArrayList<List<Machine>>();
            for (Routing step : steps) {
                List<Machine> ofType = operational(step.getMachineType(), machines);
                if (ofType.isEmpty()) {
                    break;
                }
                candidates.add(ofType);
            }
            if (candidates.size() < steps.size()) {
                result.add(PlannedEntry.skipped(order.getOrderId(), SkipReason.NO_MACHINE));
                continue;
            }

            Map<String, Integer> needs = materialNeeds(order, bom.get(order.getProductId()));
            if (needs == null || !covered(needs, stock)) {
                result.add(PlannedEntry.skipped(order.getOrderId(),
                        SkipReason.INSUFFICIENT_MATERIAL));
                continue;
            }

            Map<String, Long> free = new HashMap<String, Long>(machineFree);
            Map<String, String> last = new HashMap<String, String>(lastProduct);
            List<PlannedSegment> segments = new ArrayList<PlannedSegment>();
            long previousEnd = horizon;
            boolean placed = true;
            for (int i = 0; i < steps.size(); i++) {
                Routing step = steps.get(i);
                long runMinutes = ceilToLong(step.getMinutesPerUnit()
                        .multiply(BigDecimal.valueOf(order.getQuantity())));
                long setupMinutes = ceilToLong(step.getSetupMinutes());

                Machine best = null;
                List<Booking> bestBookings = null;
                long bestEnd = 0L;
                for (Machine m : candidates.get(i)) {
                    long earliest = Math.max(Math.max(horizon, previousEnd), free.get(m.getMachineId()));
                    boolean sameProduct = order.getProductId().equals(last.get(m.getMachineId()));
                    long setup = sameProduct || runMinutes == 0 ? 0L : setupMinutes;
                    List<Booking> bookings = calendar(calendars, m).book(earliest, setup, runMinutes, limit);
                    if (bookings == null) {
                        continue;
                    }
                    long end = bookings.get(bookings.size() - 1).getEnd();
                    if (best == null || end < bestEnd
                            || (end == bestEnd && m.getMachineId().compareTo(best.getMachineId()) < 0)) {
                        best = m;
                        bestBookings = bookings;
                        bestEnd = end;
                    }
                }
                if (best == null) {
                    placed = false;
                    break;
                }
                for (Booking b : bestBookings) {
                    segments.add(new PlannedSegment(step.getStepNo(), best.getMachineId(), b.getType(),
                            b.getStart(), b.getEnd()));
                }
                free.put(best.getMachineId(), bestEnd);
                last.put(best.getMachineId(), order.getProductId());
                previousEnd = bestEnd;
            }
            if (!placed) {
                result.add(PlannedEntry.skipped(order.getOrderId(), SkipReason.NO_CAPACITY));
                continue;
            }

            machineFree = free;
            lastProduct = last;
            for (Map.Entry<String, Integer> need : needs.entrySet()) {
                stock.put(need.getKey(), onHand(stock, need.getKey()) - need.getValue());
            }
            result.add(PlannedEntry.scheduled(order.getOrderId(), segments, needs,
                    isLate(previousEnd, order.getDueDate())));
        }
        return result;
    }

    /** Steps sorted by step number, checked for negative times. */
    private static List<Routing> steps(List<Routing> routing) {
        if (routing == null) {
            return Collections.emptyList();
        }
        List<Routing> steps = new ArrayList<Routing>(routing);
        Collections.sort(steps, STEP_ORDER);
        for (Routing r : steps) {
            if (r.getSetupMinutes().signum() < 0 || r.getMinutesPerUnit().signum() < 0) {
                throw new IllegalArgumentException("Routing of " + r.getProductId() + " step "
                        + r.getStepNo() + " has negative setup or run minutes");
            }
        }
        return steps;
    }

    /** Operational machines of a type, ordered by machine id. */
    private static List<Machine> operational(String type, List<Machine> machines) {
        List<Machine> result = new ArrayList<Machine>();
        for (Machine m : machines) {
            if (type.equals(m.getType()) && OPERATIONAL.equals(m.getStatus())) {
                result.add(m);
            }
        }
        Collections.sort(result, new Comparator<Machine>() {
            @Override
            public int compare(Machine a, Machine b) {
                return a.getMachineId().compareTo(b.getMachineId());
            }
        });
        return result;
    }

    private static MachineCalendar calendar(Map<String, MachineCalendar> calendars, Machine m) {
        MachineCalendar c = calendars.get(m.getMachineId());
        return c == null ? MachineCalendar.alwaysOpen() : c;
    }

    private static boolean isLate(long finish, Date due) {
        if (due == null) {
            return false;
        }
        ZoneId zone = ZoneId.systemDefault();
        LocalDate day = Instant.ofEpochMilli(due.getTime()).atZone(zone).toLocalDate();
        return finish > day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli();
    }

    /**
     * Material quantities the order consumes, or {@code null} when a quantity does not fit
     * in an {@code int}: no stock level can cover it.
     *
     * @throws IllegalArgumentException for a negative quantity per unit
     */
    private static Map<String, Integer> materialNeeds(ProductionOrder order, List<BomLine> lines) {
        Map<String, Long> totals = new LinkedHashMap<String, Long>();
        if (lines != null) {
            BigDecimal qty = BigDecimal.valueOf(order.getQuantity());
            for (BomLine line : lines) {
                if (line.getQtyPerUnit().signum() < 0) {
                    throw new IllegalArgumentException("Bill of materials of " + line.getProductId()
                            + " has a negative quantity per unit for " + line.getMaterialId());
                }
                long need = ceilToLong(line.getQtyPerUnit().multiply(qty));
                Long previous = totals.get(line.getMaterialId());
                totals.put(line.getMaterialId(), previous == null ? need : previous + need);
            }
        }
        Map<String, Integer> needs = new LinkedHashMap<String, Integer>();
        for (Map.Entry<String, Long> total : totals.entrySet()) {
            if (total.getValue() > Integer.MAX_VALUE) {
                return null;
            }
            needs.put(total.getKey(), total.getValue().intValue());
        }
        return needs;
    }

    private static boolean covered(Map<String, Integer> needs, Map<String, Integer> stock) {
        for (Map.Entry<String, Integer> need : needs.entrySet()) {
            if (need.getValue() > onHand(stock, need.getKey())) {
                return false;
            }
        }
        return true;
    }

    private static int onHand(Map<String, Integer> stock, String materialId) {
        Integer qty = stock.get(materialId);
        return qty == null ? 0 : qty;
    }

    private static long ceilToLong(BigDecimal value) {
        return value.setScale(0, RoundingMode.CEILING).longValueExact();
    }

    private static int compareDates(Date a, Date b) {
        if (a == null) {
            return b == null ? 0 : 1;
        }
        if (b == null) {
            return -1;
        }
        return a.compareTo(b);
    }
}
