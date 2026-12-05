package com.example.erp.schedule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.Before;
import org.junit.Test;

import com.example.erp.model.BomLine;
import com.example.erp.model.Machine;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.Routing;

public class SchedulePlannerTest {

    private static final long MINUTE = 60000L;
    private static final Date HORIZON = new Date(1488355200000L); // 2017-03-01T00:00Z

    private final SchedulePlanner planner = new SchedulePlanner();

    private List<ProductionOrder> orders;
    private List<Machine> machines;
    private Map<String, Routing> routings;
    private Map<String, List<BomLine>> bom;
    private Map<String, Integer> stock;

    @Before
    public void setUp() {
        orders = new ArrayList<ProductionOrder>();
        machines = new ArrayList<Machine>();
        routings = new HashMap<String, Routing>();
        bom = new HashMap<String, List<BomLine>>();
        stock = new HashMap<String, Integer>();
        // Declared material-free so the sequencing tests need no BOM; tests that add BOM
        // lines for these products still get them checked and consumed.
        routings.put("FG-100", new Routing("FG-100", "CNC", new BigDecimal("1.5"), false));
        routings.put("FG-200", new Routing("FG-200", "PRESS", new BigDecimal("2"), false));
    }

    private static ProductionOrder order(String id, String product, int qty, int priority, int dueDay) {
        ProductionOrder o = new ProductionOrder();
        o.setOrderId(id);
        o.setProductId(product);
        o.setQuantity(qty);
        o.setPriority(priority);
        o.setDueDate(new Date(HORIZON.getTime() + dueDay * 24L * 60 * MINUTE));
        return o;
    }

    private static Machine machine(String id, String type, String status) {
        Machine m = new Machine();
        m.setMachineId(id);
        m.setType(type);
        m.setStatus(status);
        return m;
    }

    private List<PlannedEntry> plan() {
        return planner.plan(orders, machines, routings, bom, stock, HORIZON);
    }

    private static List<String> ids(List<PlannedEntry> entries) {
        List<String> ids = new ArrayList<String>();
        for (PlannedEntry e : entries) {
            ids.add(e.getOrderId());
        }
        return ids;
    }

    private static PlannedEntry find(List<PlannedEntry> entries, String orderId) {
        for (PlannedEntry e : entries) {
            if (e.getOrderId().equals(orderId)) {
                return e;
            }
        }
        throw new AssertionError("no entry for " + orderId);
    }

    @Test
    public void ordersAreProcessedByPriorityDescending() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-1", "FG-100", 10, 3, 5));
        orders.add(order("PO-2", "FG-100", 10, 9, 5));
        orders.add(order("PO-3", "FG-100", 10, 5, 5));

        List<PlannedEntry> result = plan();

        assertEquals(Arrays.asList("PO-2", "PO-3", "PO-1"), ids(result));
        // single machine: each job starts when the previous one ends
        assertEquals(HORIZON, find(result, "PO-2").getStartTime());
        assertEquals(find(result, "PO-2").getEndTime(), find(result, "PO-3").getStartTime());
        assertEquals(find(result, "PO-3").getEndTime(), find(result, "PO-1").getStartTime());
    }

    @Test
    public void equalPriorityIsOrderedByDueDateThenOrderId() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-C", "FG-100", 1, 5, 9));
        orders.add(order("PO-B", "FG-100", 1, 5, 2));
        orders.add(order("PO-A", "FG-100", 1, 5, 9));

        assertEquals(Arrays.asList("PO-B", "PO-A", "PO-C"), ids(plan()));
    }

    @Test
    public void twoMachinesOfOneTypeAreLoadBalanced() {
        machines.add(machine("M-02", "CNC", "OPERATIONAL"));
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-1", "FG-100", 40, 9, 1));
        orders.add(order("PO-2", "FG-100", 40, 8, 1));
        orders.add(order("PO-3", "FG-100", 40, 7, 1));

        List<PlannedEntry> result = plan();

        // both free at the horizon: tie broken by machine id
        assertEquals("M-01", find(result, "PO-1").getMachineId());
        assertEquals("M-02", find(result, "PO-2").getMachineId());
        assertEquals(HORIZON, find(result, "PO-2").getStartTime());
        // third job goes back to M-01, which frees first
        assertEquals("M-01", find(result, "PO-3").getMachineId());
        assertEquals(find(result, "PO-1").getEndTime(), find(result, "PO-3").getStartTime());
    }

    @Test
    public void machineBusyPastHorizonStartsWhenFree() {
        Machine busy = machine("M-01", "CNC", "OPERATIONAL");
        Date free = new Date(HORIZON.getTime() + 90 * MINUTE);
        busy.setNextAvailable(free);
        machines.add(busy);
        orders.add(order("PO-1", "FG-100", 2, 5, 1));

        PlannedEntry e = plan().get(0);

        assertEquals(free, e.getStartTime());
        assertEquals(free, busy.getNextAvailable());
    }

    @Test
    public void missingRoutingIsSkippedWithNoRouting() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-1", "FG-999", 5, 5, 1));

        PlannedEntry e = plan().get(0);

        assertFalse(e.isScheduled());
        assertEquals(SkipReason.NO_ROUTING, e.getSkipReason());
        assertNull(e.getMachineId());
    }

    @Test
    public void noOperationalMachineOfTypeIsSkippedWithNoMachine() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        machines.add(machine("M-02", "PRESS", "MAINTENANCE"));
        orders.add(order("PO-1", "FG-200", 5, 5, 1));

        PlannedEntry e = plan().get(0);

        assertFalse(e.isScheduled());
        assertEquals(SkipReason.NO_MACHINE, e.getSkipReason());
    }

    @Test
    public void shortageOnOneBomLineSkipsOrderAndLeavesStockUntouched() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        bom.put("FG-100", Arrays.asList(
                new BomLine("FG-100", "RM-STEEL", new BigDecimal("2")),
                new BomLine("FG-100", "RM-BOLT", new BigDecimal("4"))));
        stock.put("RM-STEEL", 100);
        stock.put("RM-BOLT", 30);
        orders.add(order("PO-BIG", "FG-100", 10, 9, 1));   // needs 20 steel, 40 bolts
        orders.add(order("PO-FIT", "FG-100", 7, 1, 1));    // needs 14 steel, 28 bolts

        List<PlannedEntry> result = plan();

        PlannedEntry big = find(result, "PO-BIG");
        assertFalse(big.isScheduled());
        assertEquals(SkipReason.INSUFFICIENT_MATERIAL, big.getSkipReason());
        assertTrue(big.getMaterialNeeds().isEmpty());

        // all 30 bolts were still there for the next order, and caller's map is unchanged
        PlannedEntry fit = find(result, "PO-FIT");
        assertTrue(fit.isScheduled());
        assertEquals(Integer.valueOf(14), fit.getMaterialNeeds().get("RM-STEEL"));
        assertEquals(Integer.valueOf(28), fit.getMaterialNeeds().get("RM-BOLT"));
        assertEquals(HORIZON, fit.getStartTime());
        assertEquals(Integer.valueOf(100), stock.get("RM-STEEL"));
        assertEquals(Integer.valueOf(30), stock.get("RM-BOLT"));
    }

    @Test
    public void successfulOrdersConsumeWorkingStock() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        bom.put("FG-100", Collections.singletonList(
                new BomLine("FG-100", "RM-STEEL", new BigDecimal("1"))));
        stock.put("RM-STEEL", 15);
        orders.add(order("PO-1", "FG-100", 10, 9, 1));
        orders.add(order("PO-2", "FG-100", 10, 8, 1));
        orders.add(order("PO-3", "FG-100", 5, 7, 1));

        List<PlannedEntry> result = plan();

        assertTrue(find(result, "PO-1").isScheduled());
        assertEquals(SkipReason.INSUFFICIENT_MATERIAL, find(result, "PO-2").getSkipReason());
        assertTrue(find(result, "PO-3").isScheduled());
    }

    @Test
    public void routedProductWithoutBomIsSkippedWithNoBomAndConsumesNothing() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        routings.put("FG-500", new Routing("FG-500", "CNC", new BigDecimal("1")));
        stock.put("RM-1", 100);
        orders.add(order("PO-NOBOM", "FG-500", 10, 9, 1));
        orders.add(order("PO-NEXT", "FG-100", 10, 1, 1));

        List<PlannedEntry> result = plan();

        PlannedEntry noBom = find(result, "PO-NOBOM");
        assertFalse(noBom.isScheduled());
        assertEquals(SkipReason.NO_BOM, noBom.getSkipReason());
        assertTrue(noBom.getMaterialNeeds().isEmpty());
        // The skipped order does not occupy the machine.
        assertEquals(HORIZON, find(result, "PO-NEXT").getStartTime());
        assertEquals(Integer.valueOf(100), stock.get("RM-1"));
    }

    @Test
    public void emptyBomListCountsAsMissingBom() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        routings.put("FG-500", new Routing("FG-500", "CNC", new BigDecimal("1")));
        bom.put("FG-500", Collections.<BomLine>emptyList());
        orders.add(order("PO-1", "FG-500", 10, 5, 1));

        assertEquals(SkipReason.NO_BOM, find(plan(), "PO-1").getSkipReason());
    }

    @Test
    public void materialFreeRoutingIsScheduledWithoutBom() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        routings.put("FG-500", new Routing("FG-500", "CNC", new BigDecimal("1"), false));
        orders.add(order("PO-1", "FG-500", 10, 5, 1));

        PlannedEntry e = find(plan(), "PO-1");

        assertTrue(e.isScheduled());
        assertTrue(e.getMaterialNeeds().isEmpty());
        assertEquals(new Date(HORIZON.getTime() + 10 * MINUTE), e.getEndTime());
    }

    @Test
    public void noMachineIsReportedBeforeMissingBom() {
        routings.put("FG-500", new Routing("FG-500", "LASER", new BigDecimal("1")));
        orders.add(order("PO-1", "FG-500", 10, 5, 1));

        assertEquals(SkipReason.NO_MACHINE, find(plan(), "PO-1").getSkipReason());
    }

    @Test
    public void laterLowerPriorityOrderFitsAfterEarlierOneIsSkipped() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-HIGH", "FG-200", 5, 9, 1));  // PRESS: no machine
        orders.add(order("PO-LOW", "FG-100", 5, 1, 1));

        List<PlannedEntry> result = plan();

        assertEquals(SkipReason.NO_MACHINE, find(result, "PO-HIGH").getSkipReason());
        PlannedEntry low = find(result, "PO-LOW");
        assertTrue(low.isScheduled());
        assertNull(low.getSkipReason());
        assertEquals("M-01", low.getMachineId());
        assertEquals(HORIZON, low.getStartTime());
    }

    @Test
    public void durationIsQuantityTimesMinutesPerUnit() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-1", "FG-100", 50, 5, 1));

        PlannedEntry e = plan().get(0);

        assertEquals(75 * MINUTE, e.getEndTime().getTime() - e.getStartTime().getTime());
    }

    @Test
    public void fractionalDurationRoundsUpToWholeMinute() {
        routings.put("FG-300", new Routing("FG-300", "CNC", new BigDecimal("0.7"), false));
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-1", "FG-300", 3, 5, 1)); // 2.1 min -> 3

        PlannedEntry e = plan().get(0);

        assertEquals(3 * MINUTE, e.getEndTime().getTime() - e.getStartTime().getTime());
    }

    @Test
    public void fractionalMaterialNeedRoundsUp() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        bom.put("FG-100", Collections.singletonList(
                new BomLine("FG-100", "RM-OIL", new BigDecimal("0.25"))));
        stock.put("RM-OIL", 3);
        orders.add(order("PO-1", "FG-100", 10, 5, 1)); // 2.5 -> 3

        PlannedEntry e = plan().get(0);

        assertTrue(e.isScheduled());
        assertEquals(Integer.valueOf(3), e.getMaterialNeeds().get("RM-OIL"));
    }

    @Test
    public void materialNeedBeyondIntRangeIsInsufficientNotWrappedNegative() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        bom.put("FG-100", Collections.singletonList(
                new BomLine("FG-100", "RM-STEEL", new BigDecimal("2"))));
        stock.put("RM-STEEL", 100);
        orders.add(order("PO-HUGE", "FG-100", 2000000000, 5, 1)); // needs 4,000,000,000

        PlannedEntry e = plan().get(0);

        assertFalse(e.isScheduled());
        assertEquals(SkipReason.INSUFFICIENT_MATERIAL, e.getSkipReason());
    }

    @Test
    public void bomLinesSummingBeyondIntRangeAreInsufficient() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        bom.put("FG-100", Arrays.asList(
                new BomLine("FG-100", "RM-STEEL", new BigDecimal("1")),
                new BomLine("FG-100", "RM-STEEL", new BigDecimal("1"))));
        stock.put("RM-STEEL", Integer.MAX_VALUE);
        orders.add(order("PO-HUGE", "FG-100", 1500000000, 5, 1)); // 2 x 1,500,000,000

        PlannedEntry e = plan().get(0);

        assertFalse(e.isScheduled());
        assertEquals(SkipReason.INSUFFICIENT_MATERIAL, e.getSkipReason());
        assertEquals(Integer.valueOf(Integer.MAX_VALUE), stock.get("RM-STEEL"));
    }

    @Test
    public void negativeBomQuantityIsRejectedInsteadOfAddingStock() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        bom.put("FG-100", Collections.singletonList(
                new BomLine("FG-100", "RM-STEEL", new BigDecimal("-1"))));
        stock.put("RM-STEEL", 0);
        orders.add(order("PO-1", "FG-100", 10, 5, 1));

        try {
            plan();
            fail("expected a negative bill-of-materials quantity to be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("RM-STEEL"));
        }
    }

    @Test
    public void negativeOrderQuantityIsRejected() {
        machines.add(machine("M-01", "CNC", "OPERATIONAL"));
        orders.add(order("PO-NEG", "FG-100", -5, 5, 1));

        try {
            plan();
            fail("expected a negative order quantity to be rejected");
        } catch (IllegalArgumentException expected) {
            assertTrue(expected.getMessage(), expected.getMessage().contains("PO-NEG"));
        }
    }
}
