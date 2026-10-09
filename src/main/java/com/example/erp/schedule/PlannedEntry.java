package com.example.erp.schedule;

import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The planner's decision for one order: either a machine and time window together with
 * the material quantities it consumes, or the reason it was skipped.
 */
public final class PlannedEntry {

    private final String orderId;
    private final String machineId;
    private final Date startTime;
    private final Date endTime;
    private final Map<String, Integer> materialNeeds;
    private final SkipReason skipReason;

    private PlannedEntry(String orderId, String machineId, Date startTime, Date endTime,
            Map<String, Integer> materialNeeds, SkipReason skipReason) {
        this.orderId = orderId;
        this.machineId = machineId;
        this.startTime = startTime;
        this.endTime = endTime;
        this.materialNeeds = materialNeeds;
        this.skipReason = skipReason;
    }

    public static PlannedEntry scheduled(String orderId, String machineId, Date startTime,
            Date endTime, Map<String, Integer> materialNeeds) {
        return new PlannedEntry(orderId, machineId, new Date(startTime.getTime()),
                new Date(endTime.getTime()),
                Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(materialNeeds)),
                null);
    }

    public static PlannedEntry skipped(String orderId, SkipReason reason) {
        return new PlannedEntry(orderId, null, null, null,
                Collections.<String, Integer>emptyMap(), reason);
    }

    public boolean isScheduled() {
        return skipReason == null;
    }

    public String getOrderId() {
        return orderId;
    }

    /** Machine the order runs on; null when skipped. */
    public String getMachineId() {
        return machineId;
    }

    /** Start of the run; null when skipped. */
    public Date getStartTime() {
        return startTime == null ? null : new Date(startTime.getTime());
    }

    /** End of the run; null when skipped. */
    public Date getEndTime() {
        return endTime == null ? null : new Date(endTime.getTime());
    }

    /** Material id to whole units consumed; empty when skipped. */
    public Map<String, Integer> getMaterialNeeds() {
        return materialNeeds;
    }

    /** Why the order was not placed; null when scheduled. */
    public SkipReason getSkipReason() {
        return skipReason;
    }
}
