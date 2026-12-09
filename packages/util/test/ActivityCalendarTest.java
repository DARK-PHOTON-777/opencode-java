package opencode.util;

import static opencode.util.ActivityCalendar.*;
import static org.junit.jupiter.api.Assertions.*;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActivityCalendarTest {
    static long d(int y, int m0, int day) {
        return LocalDate.of(y, m0 + 1, day).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    static final List<Activity> ACT = List.of(new Activity("2026-01-01", 1), new Activity("2026-01-02", 50));

    static Input input(long from, long to, double maxWeeks, List<Activity> activity) {
        return new Input(activity, from, to, maxWeeks);
    }

    static Input base() {
        return input(d(2026, 0, 1), d(2026, 0, 8), 53, ACT);
    }

    static List<Day> positive(Result c) {
        return c.weeks().stream().flatMap(List::stream).filter(x -> x.steps() > 0).toList();
    }

    @Test
    @DisplayName("aligns Monday-first weeks and excludes cells outside the end-exclusive range")
    void aligns() {
        var c = activityCalendar(base());
        assertFalse(c.clipped());
        assertEquals(2, c.weeks().size());
        assertEquals(new Day("2025-12-29", 0, -1), c.weeks().get(0).get(0));
        assertEquals(new Day("2026-01-01", 1, 2), c.weeks().get(0).get(3));
        assertEquals(new Day("2026-01-02", 50, 4), c.weeks().get(0).get(4));
        assertEquals(new Day("2026-01-07", 0, 0), c.weeks().get(1).get(2));
        assertEquals(-1, c.weeks().get(1).get(3).level());
        assertEquals(List.of(new Month(0, "Jan", 2)), c.months());
    }

    @Test
    @DisplayName("clips to the latest weeks and keeps empty days distinct from out-of-range cells")
    void clips() {
        var b = base();
        var c = activityCalendar(input(b.from(), b.to(), 1, List.of()));
        assertTrue(c.clipped());
        assertEquals(1, c.weeks().size());
        assertEquals(new Day("2026-01-05", 0, 0), c.weeks().get(0).get(0));
        assertEquals(-1, c.weeks().get(0).get(3).level());
    }

    @Test
    @DisplayName("caps long histories at 53 weeks")
    void caps() {
        var b = base();
        var c = activityCalendar(input(d(2020, 0, 1), b.to(), 200, b.activity()));
        assertTrue(c.clipped());
        assertEquals(53, c.weeks().size());
        assertEquals("2026-01-07", c.weeks().get(c.weeks().size() - 1).get(2).date());
        assertEquals(53, c.months().stream().mapToInt(Month::span).sum());
    }

    @Test
    @DisplayName("returns month positions and spans for partial first and last months")
    void months() {
        var b = base();
        var c = activityCalendar(input(d(2026, 3, 29), d(2026, 4, 20), b.maxWeeks(), b.activity()));
        assertEquals(List.of(new Month(0, "Apr", 1), new Month(1, "May", 3)), c.months());
        var partial = activityCalendar(input(d(2026, 3, 1), d(2026, 3, 2), b.maxWeeks(), b.activity()));
        assertEquals(List.of(new Month(0, "Apr", 1)), partial.months());
    }

    @Test
    @DisplayName("places month labels across a year boundary")
    void yearBoundary() {
        var b = base();
        var c = activityCalendar(input(d(2025, 11, 22), d(2026, 0, 12), b.maxWeeks(), b.activity()));
        assertEquals(List.of(new Month(0, "Dec", 1), new Month(1, "Jan", 2)), c.months());
    }

    @Test
    @DisplayName("keeps exactly seven distinct cells per week across DST and leap days")
    void dstLeap() {
        var c = activityCalendar(input(d(2024, 1, 26), d(2024, 2, 12), 53,
            List.of(new Activity("2024-02-29", 1), new Activity("2024-03-10", 1))));
        assertEquals(3, c.weeks().size());
        assertEquals(List.of("2024-02-29", "2024-03-10"), positive(c).stream().map(Day::date).toList());
        var all = new HashSet<String>();
        c.weeks().stream().flatMap(List::stream).forEach(x -> all.add(x.date()));
        assertEquals(21, all.size());
    }

    @Test
    @DisplayName("uses the highest intensity for a single distinct positive count")
    void single() {
        var b = base();
        var act = b.activity().stream().map(x -> new Activity(x.date(), 10)).toList();
        var c = activityCalendar(input(b.from(), b.to(), b.maxWeeks(), act));
        assertEquals(List.of(4, 4), positive(c).stream().map(Day::level).toList());
    }

    @Test
    @DisplayName("ranks distinct activity counts in four levels")
    void ranks() {
        var b = base();
        var act = new ArrayList<Activity>();
        for (int i = 0; i < 8; i++) act.add(new Activity("2026-01-0" + (i + 1), i + 1));
        var c = activityCalendar(input(b.from(), d(2026, 0, 10), b.maxWeeks(), act));
        assertEquals(List.of(1, 1, 2, 2, 3, 3, 4, 4), positive(c).stream().map(Day::level).toList());
    }

    @Test
    @DisplayName("keeps intensity relative to the requested range when older weeks are clipped")
    void relative() {
        var b = base();
        var c = activityCalendar(input(b.from(), b.to(), 1,
            List.of(new Activity("2026-01-01", 50), new Activity("2026-01-05", 1))));
        assertEquals(2, c.weeks().get(0).get(0).level());
    }

    @Test
    @DisplayName("returns an empty calendar for an empty range")
    void empty() {
        var b = base();
        assertEquals(new Result(List.of(), List.of(), false),
            activityCalendar(input(b.from(), b.from(), b.maxWeeks(), List.of())));
    }
}
