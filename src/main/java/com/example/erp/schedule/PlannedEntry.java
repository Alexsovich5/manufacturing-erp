package com.example.erp.schedule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The planner's decision for one order: either the machine time booked for each of its
 * routing steps together with the material quantities it consumes, or the reason it was
 * skipped.
 */
public final class PlannedEntry {

    private final String orderId;
    private final List<PlannedSegment> segments;
    private final Map<String, Integer> materialNeeds;
    private final boolean late;
    private final SkipReason skipReason;

    private PlannedEntry(String orderId, List<PlannedSegment> segments,
            Map<String, Integer> materialNeeds, boolean late, SkipReason skipReason) {
        this.orderId = orderId;
        this.segments = segments;
        this.materialNeeds = materialNeeds;
        this.late = late;
        this.skipReason = skipReason;
    }

    /**
     * @param segments the bookings in time order; at least one
     * @param late whether the last step ends after the order's due date
     */
    public static PlannedEntry scheduled(String orderId, List<PlannedSegment> segments,
            Map<String, Integer> materialNeeds, boolean late) {
        if (segments.isEmpty()) {
            throw new IllegalArgumentException("A scheduled order needs at least one segment: " + orderId);
        }
        return new PlannedEntry(orderId,
                Collections.unmodifiableList(new ArrayList<PlannedSegment>(segments)),
                Collections.unmodifiableMap(new LinkedHashMap<String, Integer>(materialNeeds)),
                late, null);
    }

    public static PlannedEntry skipped(String orderId, SkipReason reason) {
        return new PlannedEntry(orderId, Collections.<PlannedSegment>emptyList(),
                Collections.<String, Integer>emptyMap(), false, reason);
    }

    public boolean isScheduled() {
        return skipReason == null;
    }

    public String getOrderId() {
        return orderId;
    }

    /** Booked machine time in time order; empty when skipped. */
    public List<PlannedSegment> getSegments() {
        return segments;
    }

    /** Machine of the first routing step; null when skipped. */
    public String getMachineId() {
        return segments.isEmpty() ? null : segments.get(0).getMachineId();
    }

    /** Start of the first segment; null when skipped. */
    public Date getStartTime() {
        return segments.isEmpty() ? null : segments.get(0).getStartTime();
    }

    /** End of the last segment, when the order is finished; null when skipped. */
    public Date getEndTime() {
        return segments.isEmpty() ? null : segments.get(segments.size() - 1).getEndTime();
    }

    /** Whether the order finishes after the end of its due date; false when skipped. */
    public boolean isLate() {
        return late;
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
