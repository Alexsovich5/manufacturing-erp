package com.example.erp.model;

import java.util.Date;

/**
 * A dated window in which a machine cannot work, such as planned maintenance or a public
 * holiday. It removes working time from the machine's shift calendar.
 */
public final class Downtime {

    private final String machineId;
    private final Date startTime;
    private final Date endTime;
    private final String reason;

    /** @throws IllegalArgumentException when the window does not end after it starts */
    public Downtime(String machineId, Date startTime, Date endTime, String reason) {
        if (!endTime.after(startTime)) {
            throw new IllegalArgumentException("Downtime of " + machineId + " ends at " + endTime
                    + ", not after its start " + startTime);
        }
        this.machineId = machineId;
        this.startTime = new Date(startTime.getTime());
        this.endTime = new Date(endTime.getTime());
        this.reason = reason;
    }

    public String getMachineId() {
        return machineId;
    }

    public Date getStartTime() {
        return new Date(startTime.getTime());
    }

    public Date getEndTime() {
        return new Date(endTime.getTime());
    }

    public String getReason() {
        return reason;
    }
}
