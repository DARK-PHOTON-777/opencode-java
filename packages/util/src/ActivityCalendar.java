package opencode.util;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeSet;

/** Upstream activity-calendar.ts. Times are epoch millis (JS `getTime()`). */
public final class ActivityCalendar {
    private ActivityCalendar() {}

    public record Activity(String date, long steps) {}

    public record Input(List<Activity> activity, long from, long to, double maxWeeks) {}

    public record Day(String date, long steps, int level) {}

    public record Month(int week, String label, int span) {}

    public record Result(List<List<Day>> weeks, List<Month> months, boolean clipped) {}

    private static long ordinal(long time) {
        // Extract local dates first, then use UTC ordinals so DST cannot add or drop cells.
        return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay();
    }

    private static String key(long epochDay) {
        return LocalDate.ofEpochDay(epochDay).toString();
    }

    public static Result activityCalendar(Input input) {
        long from = ordinal(input.from());
        long to = ordinal(input.to() - 1);
        long utcDay = Math.floorMod(from + 4, 7L); // 0 = Sunday
        long monday = from - ((utcDay + 6) % 7);
        long total = input.to() <= input.from() ? 0 : Math.floorDiv(to - monday, 7L) + 1;
        long count = Math.min(total, Math.min(53L, (long) Math.max(1.0, Math.floor(input.maxWeeks()))));
        long start = monday + Math.max(0, total - count) * 7;
        Map<String, Long> values = new HashMap<>();
        for (Activity d : input.activity()) values.put(d.date(), d.steps());
        TreeSet<Long> set = new TreeSet<>();
        for (long s : values.values()) if (s > 0) set.add(s);
        List<Long> levels = new ArrayList<>(set);
        List<List<Day>> weeks = new ArrayList<>();
        for (int week = 0; week < count; week++) {
            List<Day> days = new ArrayList<>();
            for (int day = 0; day < 7; day++) {
                long date = start + week * 7L + day;
                String k = key(date);
                long steps = values.getOrDefault(k, 0L);
                int level;
                if (date < from || date > to) level = -1;
                else if (steps == 0) level = 0;
                else level = (int) Math.max(1, Math.ceil(((levels.indexOf(steps) + 1.0) / levels.size()) * 4));
                days.add(new Day(k, steps, level));
            }
            weeks.add(List.copyOf(days));
        }
        // Thursday identifies the month owning most of a week; partial edge weeks stay inside the range.
        List<String> labels = new ArrayList<>();
        for (int week = 0; week < count; week++) {
            long d = Math.min(to, Math.max(from, start + week * 7L + 3));
            labels.add(LocalDate.ofEpochDay(d).getMonth().getDisplayName(TextStyle.SHORT, Locale.US));
        }
        List<Month> kept = new ArrayList<>();
        for (int week = 0; week < count; week++) {
            if (week == 0 || !labels.get(week).equals(labels.get(week - 1))) kept.add(new Month(week, labels.get(week), 0));
        }
        List<Month> months = new ArrayList<>();
        for (int i = 0; i < kept.size(); i++) {
            Month m = kept.get(i);
            int next = i + 1 < kept.size() ? kept.get(i + 1).week() : (int) count;
            months.add(new Month(m.week(), m.label(), next - m.week()));
        }
        return new Result(List.copyOf(weeks), List.copyOf(months), count < total);
    }
}
