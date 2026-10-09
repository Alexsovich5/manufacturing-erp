package com.example.erp;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;

import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.List;

import org.junit.Test;

public class ModelTest {

    @Test
    public void productionOrderRoundTripsAllFields() {
        Date due = new Date(1490000000000L);
        ProductionOrder order = new ProductionOrder();
        order.setOrderId("PO-1001");
        order.setProductId("FG-100");
        order.setQuantity(25);
        order.setPriority(3);
        order.setDueDate(due);
        order.setRequiredMachineType("CNC");

        assertEquals("PO-1001", order.getOrderId());
        assertEquals("FG-100", order.getProductId());
        assertEquals(25, order.getQuantity());
        assertEquals(3, order.getPriority());
        assertEquals(due, order.getDueDate());
        assertEquals("CNC", order.getRequiredMachineType());
    }

    @Test
    public void machineRoundTripsAllFields() {
        Date next = new Date(1490003600000L);
        Machine machine = new Machine();
        machine.setMachineId("M-01");
        machine.setType("CNC");
        machine.setCapacityPerHour(12);
        machine.setStatus("OPERATIONAL");
        machine.setNextAvailable(next);

        assertEquals("M-01", machine.getMachineId());
        assertEquals("CNC", machine.getType());
        assertEquals(12, machine.getCapacityPerHour());
        assertEquals("OPERATIONAL", machine.getStatus());
        assertEquals(next, machine.getNextAvailable());
    }

    @Test
    public void scheduleEntryRoundTripsAllFields() {
        Date start = new Date(1490000000000L);
        Date end = new Date(1490007200000L);
        ScheduleEntry entry = new ScheduleEntry();
        entry.setOrderId("PO-1001");
        entry.setMachineId("M-01");
        entry.setStartTime(start);
        entry.setEndTime(end);
        entry.setStatus("SCHEDULED");

        assertEquals("PO-1001", entry.getOrderId());
        assertEquals("M-01", entry.getMachineId());
        assertEquals(start, entry.getStartTime());
        assertEquals(end, entry.getEndTime());
        assertEquals("SCHEDULED", entry.getStatus());
    }

    @Test
    public void newMachineIsAvailableFromEpoch() {
        Machine machine = new Machine();
        assertNotNull(machine.getNextAvailable());
        assertEquals(0L, machine.getNextAvailable().getTime());
    }

    @Test
    public void machinesWithDefaultAvailabilityCanBeOrderedByNextAvailable() {
        Machine fresh = new Machine();
        fresh.setMachineId("M-NEW");
        Machine busy = new Machine();
        busy.setMachineId("M-BUSY");
        busy.setNextAvailable(new Date(1490000000000L));

        List<Machine> machines = Arrays.asList(busy, fresh);
        Machine first = Collections.min(machines, Comparator.comparing(Machine::getNextAvailable));
        assertEquals("M-NEW", first.getMachineId());
    }
}
