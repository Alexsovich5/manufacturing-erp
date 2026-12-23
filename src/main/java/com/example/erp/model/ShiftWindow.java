package com.example.erp.model;

/**
 * One weekly working window of a machine: on {@code dayOfWeek} (1 = Monday ... 7 = Sunday)
 * the machine works from {@code startMinute} to {@code endMinute}, counted in minutes from
 * local midnight in the configured schedule time zone. A shift that crosses midnight is
 * stored as two windows, one on each day.
 */
public final class ShiftWindow {

    public static final int MINUTES_PER_DAY = 1440;

    private final String machineId;
    private final int dayOfWeek;
    private final int startMinute;
    private final int endMinute;

    /**
     * @throws IllegalArgumentException when the day is not 1-7 or the minutes are not
     *         {@code 0 <= start < end <= 1440}
     */
    public ShiftWindow(String machineId, int dayOfWeek, int startMinute, int endMinute) {
        if (dayOfWeek < 1 || dayOfWeek > 7) {
            throw new IllegalArgumentException("Shift of " + machineId + " has day of week " + dayOfWeek
                    + "; expected 1 (Monday) to 7 (Sunday)");
        }
        if (startMinute < 0 || endMinute > MINUTES_PER_DAY || startMinute >= endMinute) {
            throw new IllegalArgumentException("Shift of " + machineId + " on day " + dayOfWeek
                    + " runs from minute " + startMinute + " to " + endMinute
                    + "; expected 0 <= start < end <= " + MINUTES_PER_DAY);
        }
        this.machineId = machineId;
        this.dayOfWeek = dayOfWeek;
        this.startMinute = startMinute;
        this.endMinute = endMinute;
    }

    public String getMachineId() {
        return machineId;
    }

    public int getDayOfWeek() {
        return dayOfWeek;
    }

    public int getStartMinute() {
        return startMinute;
    }

    public int getEndMinute() {
        return endMinute;
    }
}
