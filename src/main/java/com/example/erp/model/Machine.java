package com.example.erp.model;

import java.util.Date;

/**
 * A work centre machine. {@code nextAvailable} starts at the epoch so a machine with no
 * scheduled work is free immediately and can always be compared by availability.
 * {@code lastProductId} is the product of its latest scheduled work, or null when it has
 * none; the planner charges setup time when the next product differs.
 */
public class Machine {

    private String machineId;
    private String type;
    private int capacityPerHour;
    private String status;
    private Date nextAvailable = new Date(0L);
    private String lastProductId;

    public String getMachineId() {
        return machineId;
    }

    public void setMachineId(String machineId) {
        this.machineId = machineId;
    }

    public String getType() {
        return type;
    }

    public void setType(String type) {
        this.type = type;
    }

    public int getCapacityPerHour() {
        return capacityPerHour;
    }

    public void setCapacityPerHour(int capacityPerHour) {
        this.capacityPerHour = capacityPerHour;
    }

    public String getStatus() {
        return status;
    }

    public void setStatus(String status) {
        this.status = status;
    }

    public Date getNextAvailable() {
        return nextAvailable;
    }

    public void setNextAvailable(Date nextAvailable) {
        this.nextAvailable = nextAvailable;
    }

    public String getLastProductId() {
        return lastProductId;
    }

    public void setLastProductId(String lastProductId) {
        this.lastProductId = lastProductId;
    }
}
