package com.example.erp.schedule;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.List;

import org.junit.Test;

import com.example.erp.model.Downtime;
import com.example.erp.model.ShiftWindow;
import com.example.erp.schedule.MachineCalendar.Booking;

public class MachineCalendarTest {

    private static final ZoneId UTC = ZoneOffset.UTC;
    private static final long DAY = 24L * 60 * 60000;
    private static final long FAR = at("2018-01-01T00:00");

    /** Epoch millis of a UTC local date-time. */
    private static long at(String localDateTime) {
        return at(localDateTime, UTC);
    }

    private static long at(String localDateTime, ZoneId zone) {
        return LocalDateTime.parse(localDateTime).atZone(zone).toInstant().toEpochMilli();
    }

    /** Monday to Friday, start to end in minutes. */
    private static List<ShiftWindow> weekdays(String machine, int start, int end) {
        List<ShiftWindow> shifts = new ArrayList<ShiftWindow>();
        for (int d = 1; d <= 5; d++) {
            shifts.add(new ShiftWindow(machine, d, start, end));
        }
        return shifts;
    }

    private static Downtime down(String from, String to) {
        return new Downtime("M", new Date(at(from)), new Date(at(to)), "maintenance");
    }

    private static MachineCalendar calendar(List<ShiftWindow> shifts, Downtime... downtime) {
        return new MachineCalendar(shifts, Arrays.asList(downtime), UTC);
    }

    private static String describe(List<Booking> bookings) {
        if (bookings == null) {
            return "null";
        }
        StringBuilder sb = new StringBuilder();
        for (Booking b : bookings) {
            if (sb.length() > 0) {
                sb.append(", ");
            }
            sb.append(b.getType()).append(' ')
                    .append(LocalDateTime.ofEpochSecond(b.getStart() / 1000, 0, ZoneOffset.UTC))
                    .append('-')
                    .append(LocalDateTime.ofEpochSecond(b.getEnd() / 1000, 0, ZoneOffset.UTC));
        }
        return sb.toString();
    }

    @Test
    public void noShiftsMeansAroundTheClock() {
        MachineCalendar c = MachineCalendar.alwaysOpen();
        assertEquals("RUN 2017-03-06T00:00-2017-03-06T08:20",
                describe(c.book(at("2017-03-06T00:00"), 0, 500, FAR)));
    }

    @Test
    public void runPausesAtShiftEndAndResumesNextShift() {
        MachineCalendar c = calendar(weekdays("M", 360, 1320)); // 06:00-22:00
        // Monday 16:00 + 30 min setup, 500 min run: 330 min until 22:00, 170 min on Tuesday.
        assertEquals("SETUP 2017-03-06T16:00-2017-03-06T16:30, "
                + "RUN 2017-03-06T16:30-2017-03-06T22:00, RUN 2017-03-07T06:00-2017-03-07T08:50",
                describe(c.book(at("2017-03-06T16:00"), 30, 500, FAR)));
    }

    @Test
    public void startBeforeFirstShiftWaitsForIt() {
        MachineCalendar c = calendar(weekdays("M", 360, 840)); // 06:00-14:00
        assertEquals("RUN 2017-03-06T06:00-2017-03-06T07:00",
                describe(c.book(at("2017-03-06T00:00"), 0, 60, FAR)));
    }

    @Test
    public void weekendIsSkipped() {
        MachineCalendar c = calendar(weekdays("M", 360, 840));
        // Friday 2017-03-10 13:00, 120 min: 60 on Friday, 60 on Monday 2017-03-13.
        assertEquals("RUN 2017-03-10T13:00-2017-03-10T14:00, RUN 2017-03-13T06:00-2017-03-13T07:00",
                describe(c.book(at("2017-03-10T13:00"), 0, 120, FAR)));
    }

    @Test
    public void downtimeSplitsTheRun() {
        MachineCalendar c = calendar(weekdays("M", 360, 1320),
                down("2017-03-06T10:00", "2017-03-06T14:00"));
        assertEquals("SETUP 2017-03-06T06:00-2017-03-06T06:30, RUN 2017-03-06T06:30-2017-03-06T10:00, "
                + "RUN 2017-03-06T14:00-2017-03-06T18:50",
                describe(c.book(at("2017-03-06T00:00"), 30, 500, FAR)));
    }

    @Test
    public void downtimeAppliesToAroundTheClockMachines() {
        MachineCalendar c = calendar(Collections.<ShiftWindow>emptyList(),
                down("2017-03-06T01:00", "2017-03-06T02:00"));
        assertEquals("RUN 2017-03-06T00:00-2017-03-06T01:00, RUN 2017-03-06T02:00-2017-03-06T03:00",
                describe(c.book(at("2017-03-06T00:00"), 0, 120, FAR)));
    }

    @Test
    public void overlappingDowntimeWindowsAreCombined() {
        MachineCalendar c = calendar(Collections.<ShiftWindow>emptyList(),
                down("2017-03-06T02:00", "2017-03-06T04:00"),
                down("2017-03-06T01:00", "2017-03-06T03:00"));
        assertEquals("RUN 2017-03-06T00:00-2017-03-06T01:00, RUN 2017-03-06T04:00-2017-03-06T05:00",
                describe(c.book(at("2017-03-06T00:00"), 0, 120, FAR)));
    }

    @Test
    public void setupIsNeverSplit() {
        MachineCalendar c = calendar(weekdays("M", 360, 1320));
        // 21:40 leaves 20 minutes in the shift; a 30 minute setup moves to Tuesday 06:00.
        assertEquals("SETUP 2017-03-07T06:00-2017-03-07T06:30, RUN 2017-03-07T06:30-2017-03-07T07:30",
                describe(c.book(at("2017-03-06T21:40"), 30, 60, FAR)));
    }

    @Test
    public void setupLongerThanAnyShiftCannotBePlaced() {
        MachineCalendar c = calendar(weekdays("M", 360, 420)); // one hour a day
        assertNull(c.book(at("2017-03-06T00:00"), 61, 10, FAR));
    }

    @Test
    public void nightShiftAcrossMidnightIsOneStretch() {
        List<ShiftWindow> shifts = new ArrayList<ShiftWindow>();
        shifts.add(new ShiftWindow("M", 1, 1320, 1440)); // Monday 22:00-24:00
        shifts.add(new ShiftWindow("M", 2, 0, 360));     // Tuesday 00:00-06:00
        MachineCalendar c = calendar(shifts);
        assertEquals("RUN 2017-03-06T22:00-2017-03-07T03:00",
                describe(c.book(at("2017-03-06T12:00"), 0, 300, FAR)));
    }

    @Test
    public void overlappingShiftsOfOneDayAreMerged() {
        List<ShiftWindow> shifts = new ArrayList<ShiftWindow>();
        shifts.add(new ShiftWindow("M", 1, 360, 840));
        shifts.add(new ShiftWindow("M", 1, 600, 1320));
        MachineCalendar c = calendar(shifts);
        assertEquals("RUN 2017-03-06T06:00-2017-03-06T20:00",
                describe(c.book(at("2017-03-06T00:00"), 0, 840, FAR)));
    }

    @Test
    public void workThatCannotEndByTheLimitIsRefused() {
        MachineCalendar c = calendar(weekdays("M", 360, 840));
        assertNull(c.book(at("2017-03-06T00:00"), 0, 600, at("2017-03-07T07:59")));
        assertEquals("RUN 2017-03-06T06:00-2017-03-06T14:00, RUN 2017-03-07T06:00-2017-03-07T08:00",
                describe(c.book(at("2017-03-06T00:00"), 0, 600, at("2017-03-07T08:00"))));
    }

    @Test
    public void runLongerThanTheSearchChunkStaysOneBookingAroundTheClock() {
        MachineCalendar c = MachineCalendar.alwaysOpen();
        List<Booking> b = c.book(at("2017-03-06T00:00"), 0, 20L * 24 * 60, FAR);
        assertEquals(1, b.size());
        assertEquals(at("2017-03-06T00:00") + 20 * DAY, b.get(0).getEnd());
    }

    @Test
    public void zeroWorkMarksFirstWorkingInstant() {
        MachineCalendar c = calendar(weekdays("M", 360, 840));
        assertEquals("RUN 2017-03-06T06:00-2017-03-06T06:00",
                describe(c.book(at("2017-03-06T00:00"), 0, 0, FAR)));
    }

    @Test
    public void shiftsKeepLocalTimesAcrossDaylightSaving() {
        ZoneId berlin = ZoneId.of("Europe/Berlin");
        MachineCalendar c = new MachineCalendar(weekdays("M", 360, 840), Collections.<Downtime>emptyList(),
                berlin);
        // Friday 2017-03-24 13:00 CET; clocks go forward on Sunday 2017-03-26.
        List<Booking> b = c.book(at("2017-03-24T13:00", berlin), 0, 120, FAR);
        assertEquals(2, b.size());
        assertEquals(at("2017-03-24T14:00", berlin), b.get(0).getEnd());
        assertEquals(at("2017-03-27T06:00", berlin), b.get(1).getStart()); // 06:00 CEST
        assertEquals(at("2017-03-27T07:00", berlin), b.get(1).getEnd());
    }

    @Test
    public void invalidShiftsAndDowntimeAreRejected() {
        int[][] bad = {{0, 0, 60}, {8, 0, 60}, {1, -1, 60}, {1, 60, 60}, {1, 60, 1441}};
        for (int[] b : bad) {
            try {
                new ShiftWindow("M", b[0], b[1], b[2]);
                fail("accepted " + Arrays.toString(b));
            } catch (IllegalArgumentException expected) {
                // rejected
            }
        }
        try {
            down("2017-03-06T02:00", "2017-03-06T02:00");
            fail("accepted empty downtime");
        } catch (IllegalArgumentException expected) {
            // rejected
        }
    }
}
