package com.example.erp.schedule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.example.erp.model.ScheduleEntry;

/**
 * Outcome of one scheduling run: the schedule rows that were persisted (one per setup or
 * run segment, in planning order), the orders that could not be placed together with the
 * reason, and the placed orders that finish after their due date.
 */
public final class ScheduleResult {

    private final List<ScheduleEntry> scheduled;
    private final Map<String, SkipReason> skipped;
    private final List<String> late;

    public ScheduleResult(List<ScheduleEntry> scheduled, Map<String, SkipReason> skipped) {
        this(scheduled, skipped, Collections.<String>emptyList());
    }

    public ScheduleResult(List<ScheduleEntry> scheduled, Map<String, SkipReason> skipped, List<String> late) {
        this.scheduled = Collections.unmodifiableList(new ArrayList<ScheduleEntry>(scheduled));
        this.skipped = Collections.unmodifiableMap(new LinkedHashMap<String, SkipReason>(skipped));
        this.late = Collections.unmodifiableList(new ArrayList<String>(late));
    }

    /** Every persisted schedule row, grouped by order in planning order, in time order within an order. */
    public List<ScheduleEntry> getScheduled() {
        return scheduled;
    }

    /** Ids of the placed orders, in planning order. */
    public List<String> getScheduledOrders() {
        Set<String> ids = new LinkedHashSet<String>();
        for (ScheduleEntry e : scheduled) {
            ids.add(e.getOrderId());
        }
        return Collections.unmodifiableList(new ArrayList<String>(ids));
    }

    /** Order id to skip reason. */
    public Map<String, SkipReason> getSkipped() {
        return skipped;
    }

    /** Ids of placed orders that finish after the end of their due date, in planning order. */
    public List<String> getLate() {
        return late;
    }
}
