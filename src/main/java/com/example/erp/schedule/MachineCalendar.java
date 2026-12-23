package com.example.erp.schedule;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

import com.example.erp.model.Downtime;
import com.example.erp.model.ShiftWindow;

/**
 * Working time of one machine: its weekly shift windows minus its downtime windows.
 *
 * <p>A machine without shift windows works around the clock, as before shifts existed;
 * downtime still applies to it. Shift windows are wall-clock times in the calendar's time
 * zone, so a shift keeps its local start and end across a daylight-saving change. Windows
 * that touch, on the same day or across midnight, form one continuous stretch of work.
 *
 * <p>The calendar is immutable and has no database access.
 */
public final class MachineCalendar {

    static final long MILLIS_PER_MINUTE = 60000L;

    /** How much calendar is expanded at a time while searching for working time. */
    private static final long CHUNK_MILLIS = 7L * 24 * 60 * MILLIS_PER_MINUTE;

    private static final MachineCalendar ALWAYS_OPEN = new MachineCalendar(
            Collections.<ShiftWindow>emptyList(), Collections.<Downtime>emptyList(), ZoneOffset.UTC);

    /** Whether a booked stretch of machine time is a changeover or production. */
    public enum SegmentType {
        SETUP, RUN
    }

    /** A contiguous stretch of machine time, in epoch milliseconds, end exclusive. */
    public static final class Booking {
        private final SegmentType type;
        private final long start;
        private final long end;

        Booking(SegmentType type, long start, long end) {
            this.type = type;
            this.start = start;
            this.end = end;
        }

        public SegmentType getType() {
            return type;
        }

        public long getStart() {
            return start;
        }

        public long getEnd() {
            return end;
        }
    }

    private final ZoneId zone;
    /** Index 1..7 (ISO day of week): merged, sorted {start, end} minute pairs; null when 24/7. */
    private final List<List<int[]>> shiftsByDay;
    /** {start, end} millisecond pairs sorted by start. */
    private final List<long[]> downtime;

    /**
     * @param shifts the machine's weekly windows; empty means it works around the clock
     * @param downtime the machine's downtime windows, in any order, may overlap
     * @param zone the time zone the shift windows are expressed in
     */
    public MachineCalendar(List<ShiftWindow> shifts, List<Downtime> downtime, ZoneId zone) {
        this.zone = zone;
        this.shiftsByDay = shifts.isEmpty() ? null : byDay(shifts);
        List<long[]> down = new ArrayList<long[]>();
        for (Downtime d : downtime) {
            down.add(new long[] {d.getStartTime().getTime(), d.getEndTime().getTime()});
        }
        Collections.sort(down, new Comparator<long[]>() {
            @Override
            public int compare(long[] a, long[] b) {
                return Long.compare(a[0], b[0]);
            }
        });
        this.downtime = Collections.unmodifiableList(down);
    }

    /** A calendar with no shifts and no downtime: always working. */
    public static MachineCalendar alwaysOpen() {
        return ALWAYS_OPEN;
    }

    /**
     * Books a setup followed by a run, starting no earlier than {@code earliest}.
     *
     * <p>The setup is never split: it takes the start of the first working stretch long
     * enough to hold it whole. The run starts right after the setup and may be split: it
     * pauses whenever working time ends (a shift end or downtime) and resumes at the next
     * working instant. With no setup and no run time, one empty RUN booking marks the first
     * working instant.
     *
     * @return the bookings in time order, or {@code null} when the work cannot end by
     *         {@code limit}
     */
    public List<Booking> book(long earliest, long setupMinutes, long runMinutes, long limit) {
        if (setupMinutes < 0 || runMinutes < 0) {
            throw new IllegalArgumentException("Negative setup or run minutes: " + setupMinutes
                    + ", " + runMinutes);
        }
        long setupMillis = Math.multiplyExact(setupMinutes, MILLIS_PER_MINUTE);
        long runMillis = Math.multiplyExact(runMinutes, MILLIS_PER_MINUTE);
        List<Booking> bookings = new ArrayList<Booking>();
        long t = earliest;

        if (setupMillis > 0) {
            while (true) {
                long[] window = nextWindow(t, limit);
                if (window == null) {
                    return null;
                }
                if (window[1] - window[0] >= setupMillis) {
                    bookings.add(new Booking(SegmentType.SETUP, window[0], window[0] + setupMillis));
                    t = window[0] + setupMillis;
                    break;
                }
                t = window[1];
            }
        }

        if (runMillis == 0) {
            if (bookings.isEmpty()) {
                long[] window = nextWindow(t, limit);
                if (window == null) {
                    return null;
                }
                bookings.add(new Booking(SegmentType.RUN, window[0], window[0]));
            }
            return bookings;
        }

        long remaining = runMillis;
        while (remaining > 0) {
            long[] window = nextWindow(t, limit);
            if (window == null) {
                return null;
            }
            long take = Math.min(remaining, window[1] - window[0]);
            bookings.add(new Booking(SegmentType.RUN, window[0], window[0] + take));
            remaining -= take;
            t = window[0] + take;
        }
        return bookings;
    }

    /**
     * The first continuous stretch of working time that ends after {@code t}, clipped so it
     * starts no earlier than {@code t} and ends no later than {@code limit}; {@code null} when
     * there is no working time in {@code [t, limit)}.
     */
    long[] nextWindow(long t, long limit) {
        long cursor = t;
        while (cursor < limit) {
            long chunkEnd = chunkEnd(cursor, limit);
            List<long[]> windows = windowsBetween(cursor, chunkEnd);
            if (windows.isEmpty()) {
                cursor = chunkEnd;
                continue;
            }
            long[] window = windows.get(0).clone();
            while (window[1] == chunkEnd && chunkEnd < limit) {
                long nextEnd = chunkEnd(chunkEnd, limit);
                List<long[]> more = windowsBetween(chunkEnd, nextEnd);
                if (more.isEmpty() || more.get(0)[0] != chunkEnd) {
                    break;
                }
                window[1] = more.get(0)[1];
                chunkEnd = nextEnd;
            }
            return window;
        }
        return null;
    }

    /**
     * Working time inside {@code [from, to)} as sorted, disjoint {start, end} pairs. Pairs
     * never touch: touching shift windows are merged into one.
     */
    List<long[]> windowsBetween(long from, long to) {
        List<long[]> base = new ArrayList<long[]>();
        if (from >= to) {
            return base;
        }
        if (shiftsByDay == null) {
            base.add(new long[] {from, to});
        } else {
            LocalDate day = Instant.ofEpochMilli(from).atZone(zone).toLocalDate();
            LocalDate last = Instant.ofEpochMilli(to).atZone(zone).toLocalDate();
            for (; !day.isAfter(last); day = day.plusDays(1)) {
                for (int[] shift : shiftsByDay.get(day.getDayOfWeek().getValue())) {
                    long start = Math.max(from, instant(day, shift[0]));
                    long end = Math.min(to, instant(day, shift[1]));
                    if (start >= end) {
                        continue;
                    }
                    long[] previous = base.isEmpty() ? null : base.get(base.size() - 1);
                    if (previous != null && previous[1] >= start) {
                        previous[1] = Math.max(previous[1], end);
                    } else {
                        base.add(new long[] {start, end});
                    }
                }
            }
        }
        return subtractDowntime(base);
    }

    private List<long[]> subtractDowntime(List<long[]> windows) {
        if (downtime.isEmpty()) {
            return windows;
        }
        List<long[]> result = new ArrayList<long[]>();
        for (long[] w : windows) {
            long cursor = w[0];
            for (long[] d : downtime) {
                if (d[1] <= cursor) {
                    continue;
                }
                if (d[0] >= w[1]) {
                    break;
                }
                if (d[0] > cursor) {
                    result.add(new long[] {cursor, d[0]});
                }
                cursor = Math.max(cursor, d[1]);
                if (cursor >= w[1]) {
                    break;
                }
            }
            if (cursor < w[1]) {
                result.add(new long[] {cursor, w[1]});
            }
        }
        return result;
    }

    private long instant(LocalDate day, int minuteOfDay) {
        return day.atStartOfDay().plusMinutes(minuteOfDay).atZone(zone).toInstant().toEpochMilli();
    }

    private static long chunkEnd(long from, long limit) {
        return limit - from <= CHUNK_MILLIS ? limit : from + CHUNK_MILLIS;
    }

    private static List<List<int[]>> byDay(List<ShiftWindow> shifts) {
        List<List<int[]>> days = new ArrayList<List<int[]>>();
        for (int d = 0; d <= 7; d++) {
            days.add(new ArrayList<int[]>());
        }
        for (ShiftWindow s : shifts) {
            days.get(s.getDayOfWeek()).add(new int[] {s.getStartMinute(), s.getEndMinute()});
        }
        for (int d = 1; d <= 7; d++) {
            List<int[]> list = days.get(d);
            Collections.sort(list, new Comparator<int[]>() {
                @Override
                public int compare(int[] a, int[] b) {
                    return Integer.compare(a[0], b[0]);
                }
            });
            List<int[]> merged = new ArrayList<int[]>();
            for (int[] s : list) {
                int[] previous = merged.isEmpty() ? null : merged.get(merged.size() - 1);
                if (previous != null && previous[1] >= s[0]) {
                    previous[1] = Math.max(previous[1], s[1]);
                } else {
                    merged.add(new int[] {s[0], s[1]});
                }
            }
            days.set(d, Collections.unmodifiableList(merged));
        }
        return Collections.unmodifiableList(days);
    }
}
