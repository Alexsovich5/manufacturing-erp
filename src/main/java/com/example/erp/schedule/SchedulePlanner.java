package com.example.erp.schedule;

import java.math.BigDecimal;
import java.math.RoundingMode;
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

/**
 * Greedy production planner with no database access.
 *
 * <p>Orders are taken by priority (highest first), then due date (earliest first), then
 * order id. Each order goes to the operational machine of its routed machine type that is
 * free earliest (ties broken by machine id), starting no earlier than the horizon start.
 * Run time is {@code ceil(quantity * minutes_per_unit)} minutes. Every bill-of-materials
 * line needs {@code ceil(quantity * qty_per_unit)} units; if any line exceeds the remaining
 * stock (or the range of an {@code int}) the order is skipped and no stock is consumed. A
 * product with no bill-of-materials lines is skipped with {@link SkipReason#NO_BOM} unless
 * its routing declares it material-free ({@link Routing#isBomRequired()} false). A
 * negative order quantity or quantity per unit is rejected with an
 * {@link IllegalArgumentException} instead of being planned.
 *
 * <p>The inputs are not modified: machine availability and stock are tracked in working
 * copies for the duration of one call.
 */
public class SchedulePlanner {

    static final String OPERATIONAL = "OPERATIONAL";
    private static final long MILLIS_PER_MINUTE = 60000L;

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

    public List<PlannedEntry> plan(List<ProductionOrder> orders, List<Machine> machines,
            Map<String, Routing> routings, Map<String, List<BomLine>> bom,
            Map<String, Integer> available, Date horizonStart) {
        List<ProductionOrder> sorted = new ArrayList<ProductionOrder>(orders);
        Collections.sort(sorted, ORDER_SEQUENCE);

        Map<String, Long> machineFree = new HashMap<String, Long>();
        for (Machine m : machines) {
            Date next = m.getNextAvailable();
            machineFree.put(m.getMachineId(), next == null ? 0L : next.getTime());
        }
        Map<String, Integer> stock = new HashMap<String, Integer>(available);

        List<PlannedEntry> result = new ArrayList<PlannedEntry>();
        for (ProductionOrder order : sorted) {
            if (order.getQuantity() < 0) {
                throw new IllegalArgumentException("Order " + order.getOrderId()
                        + " has a negative quantity: " + order.getQuantity());
            }
            Routing routing = routings.get(order.getProductId());
            if (routing == null) {
                result.add(PlannedEntry.skipped(order.getOrderId(), SkipReason.NO_ROUTING));
                continue;
            }

            Machine machine = pickMachine(routing.getMachineType(), machines, machineFree);
            if (machine == null) {
                result.add(PlannedEntry.skipped(order.getOrderId(), SkipReason.NO_MACHINE));
                continue;
            }

            List<BomLine> lines = bom.get(order.getProductId());
            if (missingBom(routing, lines)) {
                result.add(PlannedEntry.skipped(order.getOrderId(), SkipReason.NO_BOM));
                continue;
            }

            Map<String, Integer> needs = materialNeeds(order.getQuantity(), lines);
            if (needs == null || !covered(needs, stock)) {
                result.add(PlannedEntry.skipped(order.getOrderId(),
                        SkipReason.INSUFFICIENT_MATERIAL));
                continue;
            }
            for (Map.Entry<String, Integer> need : needs.entrySet()) {
                stock.put(need.getKey(), onHand(stock, need.getKey()) - need.getValue());
            }

            long start = Math.max(machineFree.get(machine.getMachineId()), horizonStart.getTime());
            long end = start + runMillis(routing, order.getQuantity());
            machineFree.put(machine.getMachineId(), end);

            result.add(PlannedEntry.scheduled(order.getOrderId(), machine.getMachineId(),
                    new Date(start), new Date(end), needs));
        }
        return result;
    }

    private static Machine pickMachine(String type, List<Machine> machines,
            Map<String, Long> machineFree) {
        Machine best = null;
        for (Machine m : machines) {
            if (!type.equals(m.getType()) || !OPERATIONAL.equals(m.getStatus())) {
                continue;
            }
            if (best == null) {
                best = m;
                continue;
            }
            long free = machineFree.get(m.getMachineId());
            long bestFree = machineFree.get(best.getMachineId());
            if (free < bestFree
                    || (free == bestFree && m.getMachineId().compareTo(best.getMachineId()) < 0)) {
                best = m;
            }
        }
        return best;
    }

    /**
     * True when the product has no bill-of-materials lines although its routing requires
     * them: such an order cannot be checked against stock and must not be scheduled.
     */
    static boolean missingBom(Routing routing, List<BomLine> lines) {
        return routing.isBomRequired() && (lines == null || lines.isEmpty());
    }

    /** Run time of {@code quantity} units in milliseconds: whole minutes, rounded up. */
    static long runMillis(Routing routing, int quantity) {
        return ceilToLong(routing.getMinutesPerUnit().multiply(BigDecimal.valueOf(quantity)))
                * MILLIS_PER_MINUTE;
    }

    /**
     * Material quantities {@code quantity} units consume, or {@code null} when a quantity
     * does not fit in an {@code int}: no stock level can cover it.
     *
     * @throws IllegalArgumentException for a negative quantity per unit
     */
    static Map<String, Integer> materialNeeds(int quantity, List<BomLine> lines) {
        Map<String, Long> totals = new LinkedHashMap<String, Long>();
        if (lines != null) {
            BigDecimal qty = BigDecimal.valueOf(quantity);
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
