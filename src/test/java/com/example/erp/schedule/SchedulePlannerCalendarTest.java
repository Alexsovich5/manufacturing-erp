package com.example.erp.schedule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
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
import com.example.erp.model.Downtime;
import com.example.erp.model.Machine;
import com.example.erp.model.ProductionOrder;
import com.example.erp.model.Routing;
import com.example.erp.model.ShiftWindow;

/**
 * Planner behaviour with shift calendars, downtime, setup times and multi-step routings.
 * The horizon starts on Monday 2017-03-06 00:00 UTC.
 */
public class SchedulePlannerCalendarTest {

    private static final Date HORIZON = new Date(at("2017-03-06T00:00"));

    private List<ProductionOrder> orders;
    private List<Machine> machines;
    private Map<String, List<Routing>> routings;
    private Map<String, List<BomLine>> bom;
    private Map<String, Integer> stock;
    private Map<String, MachineCalendar> calendars;

    @Before
    public void setUp() {
        orders = new ArrayList<ProductionOrder>();
        machines = new ArrayList<Machine>();
        routings = new HashMap<String, List<Routing>>();
        bom = new HashMap<String, List<BomLine>>();
        stock = new HashMap<String, Integer>();
        calendars = new HashMap<String, MachineCalendar>();
    }

    private static long at(String utcLocalDateTime) {
        return LocalDateTime.parse(utcLocalDateTime).toInstant(ZoneOffset.UTC).toEpochMilli();
    }

    /** Midnight of a day in the JVM zone, as due dates are read from the database. */
    private static Date due(String day) {
        return Date.from(LocalDate.parse(day).atStartOfDay(ZoneId.systemDefault()).toInstant());
    }

    private static String utc(Date d) {
        return LocalDateTime.ofEpochSecond(d.getTime() / 1000, 0, ZoneOffset.UTC).toString();
    }

    private void order(String id, String product, int qty, int priority, String dueDay) {
        ProductionOrder o = new ProductionOrder();
        o.setOrderId(id);
        o.setProductId(product);
        o.setQuantity(qty);
        o.setPriority(priority);
        o.setDueDate(due(dueDay));
        orders.add(o);
    }

    private Machine machine(String id, String type) {
        Machine m = new Machine();
        m.setMachineId(id);
        m.setType(type);
        m.setStatus("OPERATIONAL");
        machines.add(m);
        return m;
    }

    private void steps(String product, Routing... steps) {
        routings.put(product, Arrays.asList(steps));
    }

    private static Routing step(String product, int no, String type, String setup, String perUnit) {
        return new Routing(product, no, type, new BigDecimal(setup), new BigDecimal(perUnit));
    }

    private void weekdayShifts(String machineId, int start, int end, Downtime... downtime) {
        List<ShiftWindow> shifts = new ArrayList<ShiftWindow>();
        for (int d = 1; d <= 5; d++) {
            shifts.add(new ShiftWindow(machineId, d, start, end));
        }
        calendars.put(machineId, new MachineCalendar(shifts, Arrays.asList(downtime), ZoneOffset.UTC));
    }

    private List<PlannedEntry> plan() {
        return plan(new SchedulePlanner());
    }

    private List<PlannedEntry> plan(SchedulePlanner planner) {
        return planner.plan(orders, machines, routings, bom, stock, HORIZON, calendars);
    }

    private static PlannedEntry find(List<PlannedEntry> entries, String orderId) {
        for (PlannedEntry e : entries) {
            if (e.getOrderId().equals(orderId)) {
                return e;
            }
        }
        throw new AssertionError("no entry for " + orderId);
    }

    /** "step machine TYPE start-end" per segment, times in UTC. */
    private static List<String> segments(PlannedEntry e) {
        List<String> out = new ArrayList<String>();
        for (PlannedSegment s : e.getSegments()) {
            out.add(s.getStepNo() + " " + s.getMachineId() + " " + s.getType() + " "
                    + utc(s.getStartTime()).substring(5) + "-" + utc(s.getEndTime()).substring(5));
        }
        return out;
    }

    /** The worked example of the design: two steps, a maintenance window, a busy machine, a late finish. */
    @Test
    public void twoStepOrderAcrossDowntimeAndShiftEndsFinishesLate() {
        machine("CNC-01", "CNC");
        Machine cnc2 = machine("CNC-02", "CNC");
        cnc2.setNextAvailable(new Date(at("2017-03-06T16:00")));
        cnc2.setLastProductId("FG-300");
        machine("PRESS-01", "PRESS");
        weekdayShifts("CNC-01", 360, 1320, new Downtime("CNC-01", new Date(at("2017-03-06T10:00")),
                new Date(at("2017-03-06T14:00")), "maintenance"));
        weekdayShifts("CNC-02", 360, 1320);
        weekdayShifts("PRESS-01", 360, 840);
        steps("FG-100", step("FG-100", 1, "CNC", "30", "0.50"), step("FG-100", 2, "PRESS", "20", "0.50"));
        order("PO-1", "FG-100", 1000, 5, "2017-03-07");

        PlannedEntry e = find(plan(), "PO-1");

        assertTrue(e.isScheduled());
        assertEquals(Arrays.asList(
                "1 CNC-01 SETUP 03-06T06:00-03-06T06:30",
                "1 CNC-01 RUN 03-06T06:30-03-06T10:00",
                "1 CNC-01 RUN 03-06T14:00-03-06T18:50",
                "2 PRESS-01 SETUP 03-07T06:00-03-07T06:20",
                "2 PRESS-01 RUN 03-07T06:20-03-07T14:00",
                "2 PRESS-01 RUN 03-08T06:00-03-08T06:40"), segments(e));
        assertEquals("CNC-01", e.getMachineId());
        assertEquals("2017-03-08T06:40", utc(e.getEndTime()));
        assertTrue(e.isLate());
    }

    @Test
    public void orderFinishingOnItsDueDateIsNotLate() {
        machine("CNC-01", "CNC");
        steps("FG-100", step("FG-100", 1, "CNC", "0", "1"));
        order("PO-1", "FG-100", 60, 5, "2017-03-06");

        PlannedEntry e = find(plan(), "PO-1");

        assertEquals("2017-03-06T01:00", utc(e.getEndTime()));
        assertFalse(e.isLate());
    }

    @Test
    public void setupIsChargedOnProductChangeOnly() {
        Machine cnc = machine("CNC-01", "CNC");
        cnc.setLastProductId("FG-100");
        steps("FG-100", step("FG-100", 1, "CNC", "30", "1"));
        steps("FG-200", step("FG-200", 1, "CNC", "45", "1"));
        order("PO-1", "FG-100", 60, 9, "2017-03-10"); // same product as last run: no setup
        order("PO-2", "FG-200", 60, 8, "2017-03-10"); // change: 45 min setup
        order("PO-3", "FG-200", 60, 7, "2017-03-10"); // same again: no setup

        List<PlannedEntry> plan = plan();

        assertEquals(Collections.singletonList("1 CNC-01 RUN 03-06T00:00-03-06T01:00"),
                segments(find(plan, "PO-1")));
        assertEquals(Arrays.asList("1 CNC-01 SETUP 03-06T01:00-03-06T01:45", "1 CNC-01 RUN 03-06T01:45-03-06T02:45"),
                segments(find(plan, "PO-2")));
        assertEquals(Collections.singletonList("1 CNC-01 RUN 03-06T02:45-03-06T03:45"),
                segments(find(plan, "PO-3")));
    }

    @Test
    public void machineWithoutHistoryPaysSetupAndFractionsRoundUp() {
        machine("CNC-01", "CNC");
        steps("FG-100", step("FG-100", 1, "CNC", "12.25", "0.5"));
        order("PO-1", "FG-100", 3, 5, "2017-03-10");

        assertEquals(Arrays.asList("1 CNC-01 SETUP 03-06T00:00-03-06T00:13", "1 CNC-01 RUN 03-06T00:13-03-06T00:15"),
                segments(find(plan(), "PO-1")));
    }

    @Test
    public void zeroQuantityNeedsNoSetup() {
        machine("CNC-01", "CNC");
        steps("FG-100", step("FG-100", 1, "CNC", "30", "1"));
        order("PO-1", "FG-100", 0, 5, "2017-03-10");

        assertEquals(Collections.singletonList("1 CNC-01 RUN 03-06T00:00-03-06T00:00"),
                segments(find(plan(), "PO-1")));
    }

    @Test
    public void earliestFinishBeatsEarliestFree() {
        machine("CNC-01", "CNC"); // free now, but down 01:00-12:00
        Machine cnc2 = machine("CNC-02", "CNC");
        cnc2.setNextAvailable(new Date(at("2017-03-06T02:00")));
        calendars.put("CNC-01", new MachineCalendar(Collections.<ShiftWindow>emptyList(),
                Collections.singletonList(new Downtime("CNC-01", new Date(at("2017-03-06T01:00")),
                        new Date(at("2017-03-06T12:00")), "repair")), ZoneOffset.UTC));
        steps("FG-100", step("FG-100", 1, "CNC", "0", "1"));
        order("PO-1", "FG-100", 120, 5, "2017-03-10");

        assertEquals(Collections.singletonList("1 CNC-02 RUN 03-06T02:00-03-06T04:00"),
                segments(find(plan(), "PO-1")));
    }

    @Test
    public void sameProductOnAMachineCanWinThroughSavedSetup() {
        machine("CNC-01", "CNC");
        Machine cnc2 = machine("CNC-02", "CNC");
        cnc2.setLastProductId("FG-100");
        cnc2.setNextAvailable(new Date(at("2017-03-06T00:20")));
        steps("FG-100", step("FG-100", 1, "CNC", "30", "1"));
        order("PO-1", "FG-100", 60, 5, "2017-03-10");

        // CNC-01: 00:00 + 30 setup + 60 = 01:30. CNC-02: 00:20 + 60 = 01:20.
        assertEquals(Collections.singletonList("1 CNC-02 RUN 03-06T00:20-03-06T01:20"),
                segments(find(plan(), "PO-1")));
    }

    @Test
    public void stepsRunInStepOrderWhateverTheListOrder() {
        machine("CNC-01", "CNC");
        machine("PRESS-01", "PRESS");
        steps("FG-100", step("FG-100", 2, "PRESS", "0", "1"), step("FG-100", 1, "CNC", "0", "2"));
        order("PO-1", "FG-100", 30, 5, "2017-03-10");

        // The press is idle from the start but must wait for the CNC step to end.
        assertEquals(Arrays.asList("1 CNC-01 RUN 03-06T00:00-03-06T01:00", "2 PRESS-01 RUN 03-06T01:00-03-06T01:30"),
                segments(find(plan(), "PO-1")));
    }

    @Test
    public void routingThatReturnsToAMachineTypeQueuesBehindItself() {
        machine("CNC-01", "CNC");
        machine("PRESS-01", "PRESS");
        steps("FG-100", step("FG-100", 1, "CNC", "0", "1"), step("FG-100", 2, "PRESS", "0", "1"),
                step("FG-100", 3, "CNC", "0", "1"));
        order("PO-1", "FG-100", 60, 9, "2017-03-10");
        order("PO-2", "FG-100", 60, 1, "2017-03-10");

        List<PlannedEntry> plan = plan();

        assertEquals(Arrays.asList("1 CNC-01 RUN 03-06T00:00-03-06T01:00", "2 PRESS-01 RUN 03-06T01:00-03-06T02:00",
                "3 CNC-01 RUN 03-06T02:00-03-06T03:00"), segments(find(plan, "PO-1")));
        // PO-2 queues behind PO-1's last booking on CNC-01, so its steps follow at 03:00.
        assertEquals(Arrays.asList("1 CNC-01 RUN 03-06T03:00-03-06T04:00", "2 PRESS-01 RUN 03-06T04:00-03-06T05:00",
                "3 CNC-01 RUN 03-06T05:00-03-06T06:00"), segments(find(plan, "PO-2")));
    }

    @Test
    public void missingMachineForALaterStepSkipsTheWholeOrder() {
        machine("CNC-01", "CNC");
        steps("FG-100", step("FG-100", 1, "CNC", "0", "1"), step("FG-100", 2, "PAINT", "0", "1"));
        bom.put("FG-100", Collections.singletonList(new BomLine("FG-100", "RM-STEEL", BigDecimal.ONE)));
        stock.put("RM-STEEL", 100);
        order("PO-1", "FG-100", 60, 5, "2017-03-10");

        PlannedEntry e = find(plan(), "PO-1");

        assertEquals(SkipReason.NO_MACHINE, e.getSkipReason());
        assertTrue(e.getSegments().isEmpty());
    }

    @Test
    public void stepBeyondThePlanningLimitIsNoCapacityAndReleasesEverything() {
        machine("CNC-01", "CNC");
        machine("PRESS-01", "PRESS");
        weekdayShifts("PRESS-01", 360, 420); // one hour a weekday
        steps("FG-100", step("FG-100", 1, "CNC", "0", "1"), step("FG-100", 2, "PRESS", "0", "1"));
        steps("FG-200", step("FG-200", 1, "CNC", "0", "1"));
        bom.put("FG-100", Collections.singletonList(new BomLine("FG-100", "RM-STEEL", BigDecimal.ONE)));
        bom.put("FG-200", Collections.singletonList(new BomLine("FG-200", "RM-STEEL", BigDecimal.ONE)));
        stock.put("RM-STEEL", 600);
        order("PO-BIG", "FG-100", 600, 9, "2017-03-10"); // press needs 600 min = 10 weekdays
        order("PO-NEXT", "FG-200", 600, 1, "2017-03-10");

        List<PlannedEntry> plan = plan(new SchedulePlanner(7));

        assertEquals(SkipReason.NO_CAPACITY, find(plan, "PO-BIG").getSkipReason());
        // Its CNC booking and steel were released: PO-NEXT starts at the horizon with all 600.
        PlannedEntry next = find(plan, "PO-NEXT");
        assertTrue(next.isScheduled());
        assertEquals(Collections.singletonList("1 CNC-01 RUN 03-06T00:00-03-06T10:00"), segments(next));
        assertEquals(Integer.valueOf(600), next.getMaterialNeeds().get("RM-STEEL"));

        // With a longer limit the same order fits.
        assertTrue(find(plan(new SchedulePlanner(30)), "PO-BIG").isScheduled());
    }

    @Test(expected = IllegalArgumentException.class)
    public void negativeSetupIsRejected() {
        machine("CNC-01", "CNC");
        steps("FG-100", step("FG-100", 1, "CNC", "-1", "1"));
        order("PO-1", "FG-100", 1, 5, "2017-03-10");
        plan();
    }

    @Test(expected = IllegalArgumentException.class)
    public void planningLimitMustBeAtLeastOneDay() {
        new SchedulePlanner(0);
    }
}
