package com.example.erp.schedule;

import java.util.Date;

import com.example.erp.schedule.MachineCalendar.SegmentType;

/**
 * One contiguous stretch of machine time the planner booked for an order: the setup or
 * a working stretch of the run of one routing step.
 */
public final class PlannedSegment {

    private final int stepNo;
    private final String machineId;
    private final SegmentType type;
    private final long start;
    private final long end;

    public PlannedSegment(int stepNo, String machineId, SegmentType type, Date start, Date end) {
        this(stepNo, machineId, type, start.getTime(), end.getTime());
    }

    PlannedSegment(int stepNo, String machineId, SegmentType type, long start, long end) {
        this.stepNo = stepNo;
        this.machineId = machineId;
        this.type = type;
        this.start = start;
        this.end = end;
    }

    public int getStepNo() {
        return stepNo;
    }

    public String getMachineId() {
        return machineId;
    }

    public SegmentType getType() {
        return type;
    }

    public Date getStartTime() {
        return new Date(start);
    }

    public Date getEndTime() {
        return new Date(end);
    }

    /** Length in whole minutes. */
    public long getMinutes() {
        return (end - start) / MachineCalendar.MILLIS_PER_MINUTE;
    }
}
