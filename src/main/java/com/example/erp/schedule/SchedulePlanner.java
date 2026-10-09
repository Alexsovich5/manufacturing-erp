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
 * stock the order is skipped and no stock is consumed.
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

            Map<String, Integer> needs = materialNeeds(order, bom.get(order.getProductId()));
            if (!covered(needs, stock)) {
                result.add(PlannedEntry.skipped(order.getOrderId(),
                        SkipReason.INSUFFICIENT_MATERIAL));
                continue;
            }
            for (Map.Entry<String, Integer> need : needs.entrySet()) {
                stock.put(need.getKey(), onHand(stock, need.getKey()) - need.getValue());
            }

            long start = Math.max(machineFree.get(machine.getMachineId()), horizonStart.getTime());
            long minutes = ceilToLong(routing.getMinutesPerUnit()
                    .multiply(BigDecimal.valueOf(order.getQuantity())));
            long end = start + minutes * MILLIS_PER_MINUTE;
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

    private static Map<String, Integer> materialNeeds(ProductionOrder order, List<BomLine> lines) {
        Map<String, Integer> needs = new LinkedHashMap<String, Integer>();
        if (lines == null) {
            return needs;
        }
        BigDecimal qty = BigDecimal.valueOf(order.getQuantity());
        for (BomLine line : lines) {
            int need = (int) ceilToLong(line.getQtyPerUnit().multiply(qty));
            Integer previous = needs.get(line.getMaterialId());
            needs.put(line.getMaterialId(), previous == null ? need : previous + need);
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
