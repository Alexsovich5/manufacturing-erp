package com.example.erp.schedule;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.example.erp.model.ScheduleEntry;

/**
 * Outcome of one scheduling run: the entries that were persisted, in planning order, and
 * the orders that could not be placed together with the reason, also in planning order.
 */
public final class ScheduleResult {

    private final List<ScheduleEntry> scheduled;
    private final Map<String, SkipReason> skipped;

    public ScheduleResult(List<ScheduleEntry> scheduled, Map<String, SkipReason> skipped) {
        this.scheduled = Collections.unmodifiableList(new ArrayList<ScheduleEntry>(scheduled));
        this.skipped = Collections.unmodifiableMap(new LinkedHashMap<String, SkipReason>(skipped));
    }

    public List<ScheduleEntry> getScheduled() {
        return scheduled;
    }

    /** Order id to skip reason. */
    public Map<String, SkipReason> getSkipped() {
        return skipped;
    }
}
