package dev.lyn.schedule;

import java.time.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/** Zero-dependency 5-field Cron Task Scheduler (`lynj schedule:run`) (Java 8+). */
public final class LynSchedule {
    public static final class Task {
        private final String name;
        private final String expression;
        private final Runnable action;
        private volatile int overlapMinutes = 0;
        private volatile boolean oneServer = false;

        public Task(String name, String expression, Runnable action) {
            this.name = name;
            this.expression = expression;
            this.action = action;
        }

        public String name() { return name; }
        public String expression() { return expression; }
        public Runnable action() { return action; }

        /**
         * Skips a run while the previous one is still going (in any process sharing the LynCache store). The lock
         * expires after 24 hours, in case a process died holding it.
         */
        public Task withoutOverlapping() { return withoutOverlapping(1440); }
        public Task withoutOverlapping(int expiresAfterMinutes) { this.overlapMinutes = Math.max(1, expiresAfterMinutes); return this; }

        /** Runs on one server only each time it is due: the first to take the LynCache lock (needs a shared store). */
        public Task onOneServer() { this.oneServer = true; return this; }

        public boolean overlaps() { return overlapMinutes == 0; }
        public boolean runsOnOneServer() { return oneServer; }
    }

    private static final List<Task> TASKS = new CopyOnWriteArrayList<>();

    private LynSchedule() {}

    public static List<Task> tasks() { return Collections.unmodifiableList(new ArrayList<>(TASKS)); }
    public static Task cron(String name, String expr, Runnable action) {
        Task t = new Task(name, expr, action);
        TASKS.add(t);
        return t;
    }
    public static Task everyMinute(String name, Runnable action) { return cron(name, "* * * * *", action); }
    public static Task everyFiveMinutes(String name, Runnable action) { return cron(name, "*/5 * * * *", action); }
    public static Task hourly(String name, int minute, Runnable action) { return cron(name, minute + " * * * *", action); }

    public static Task dailyAt(String name, String hhmm, Runnable action) {
        String[] p = hhmm.split(":", 2);
        return cron(name, Integer.parseInt(p[1]) + " " + Integer.parseInt(p[0]) + " * * *", action);
    }

    public static Task weekly(String name, int dayOfWeek, String hhmm, Runnable action) {
        String[] p = hhmm.split(":", 2);
        return cron(name, Integer.parseInt(p[1]) + " " + Integer.parseInt(p[0]) + " * * " + dayOfWeek, action);
    }

    /**
     * True if the entry should run in the minute containing {@code time}, read as wall-clock time in its zone.
     *
     * <p>Daylight-saving changes follow Vixie cron and only affect fixed-time entries (minute and hour both not
     * starting with {@code *}). When clocks go back, the repeated hour doesn't run them a second time. When clocks
     * go forward, an entry whose time fell in the skipped stretch runs in the first minute after the change. Entries
     * whose minute or hour starts with {@code *} keep following the real clock: they run in both copies of a repeated
     * hour and not at all in a skipped one.
     */
    public static boolean matches(String expression, ZonedDateTime time) {
        String[] fields = expression.trim().split("\\s+");
        if (fields.length != 5) return false;
        boolean fixedTime = !fields[0].startsWith("*") && !fields[1].startsWith("*");
        if (matchesWallClock(fields, time.toLocalDateTime())) {
            // The second pass through a repeated hour: a fixed-time entry already ran in the first one
            return !(fixedTime && inRepeatedHour(time));
        }
        return fixedTime && matchesSkippedTime(fields, time);
    }

    private static boolean matchesWallClock(String[] fields, LocalDateTime wall) {
        int dow = wall.getDayOfWeek().getValue() % 7;
        int[] vals = { wall.getMinute(), wall.getHour(), wall.getDayOfMonth(), wall.getMonthValue(), dow };
        for (int i = 0; i < 5; i++) {
            if (!fieldMatches(fields[i], vals[i])) return false;
        }
        return true;
    }

    /** The clocks went back in the 3 hours up to {@code time}, which is in the stretch they repeat. */
    private static boolean inRepeatedHour(ZonedDateTime time) {
        long ts = time.toEpochSecond();
        long[] change = offsetChangeBefore(time);
        return change != null && change[1] < 0 && ts >= change[0] && ts < change[0] - change[1];
    }

    /**
     * In the first minute after the clocks went forward, true if the entry's time fell in the wall-clock minutes
     * that were skipped, so it runs late rather than not at all that day.
     */
    private static boolean matchesSkippedTime(String[] fields, ZonedDateTime time) {
        long ts = time.toEpochSecond();
        long[] change = offsetChangeBefore(time);
        if (change == null || change[1] <= 0 || ts < change[0] || ts >= change[0] + 60) return false;
        // The skipped wall-clock minutes: the instants from the change on, read with the old offset
        for (long wall = change[0] + change[2], end = wall + change[1]; wall < end; wall += 60) {
            if (matchesWallClock(fields, LocalDateTime.ofEpochSecond(wall, 0, ZoneOffset.UTC))) return true;
        }
        return false;
    }

    /**
     * The offset change of {@code time}'s zone in the 3 hours up to it (the window Vixie cron uses), as
     * {instant of the change, change in seconds, offset before}, or null. Offsets at instants are compared rather
     * than a transition list read, so this works the same for any ZoneId, fixed offsets included; two changes
     * within 3 hours don't happen in practice.
     */
    private static long[] offsetChangeBefore(ZonedDateTime time) {
        java.time.zone.ZoneRules rules = time.getZone().getRules();
        long lo = time.toEpochSecond() - 10800;
        long hi = time.toEpochSecond();
        int before = rules.getOffset(Instant.ofEpochSecond(lo)).getTotalSeconds();
        int after = rules.getOffset(Instant.ofEpochSecond(hi)).getTotalSeconds();
        if (before == after) return null;
        // The first second with the new offset: lo has the old one, hi the new one
        while (hi - lo > 1) {
            long mid = lo + (hi - lo) / 2;
            if (rules.getOffset(Instant.ofEpochSecond(mid)).getTotalSeconds() == before) lo = mid;
            else hi = mid;
        }
        return new long[] { hi, after - before, before };
    }

    public static List<Task> dueTasks(ZonedDateTime time) {
        return TASKS.stream().filter(t -> matches(t.expression(), time)).collect(Collectors.toList());
    }

    public static List<String> runDue() { return runDue(ZonedDateTime.now()); }

    public static List<String> runDue(ZonedDateTime time) {
        List<String> ran = new ArrayList<>();
        for (Task t : dueTasks(time)) {
            if (runLocked(t, time)) ran.add(t.name());
        }
        return ran;
    }

    private static volatile boolean warnedUnshared;

    /** Runs t unless one of its locks (LynCache.store().add) is taken; true when it ran. */
    private static boolean runLocked(Task t, ZonedDateTime time) {
        dev.lyn.cache.LynCache.Store store = dev.lyn.cache.LynCache.store();
        if (t.runsOnOneServer() && !store.shared() && !warnedUnshared) {
            warnedUnshared = true;
            System.err.println("[lyn] onOneServer() needs a shared LynCache store (FileStore on a shared disk, or RedisStore): "
                + "with the in-memory store each process decides alone");
        }
        if (t.runsOnOneServer()) {
            String minute = time.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().withSecond(0).withNano(0).toString();
            if (!store.add("lyn:schedule:ran:" + t.name() + ":" + minute, 1, 3600)) return false;
        }
        String running = "lyn:schedule:running:" + t.name();
        if (!t.overlaps() && !store.add(running, 1, t.overlapMinutes * 60)) return false;
        try {
            t.action().run();
        } finally {
            if (!t.overlaps()) store.forget(running);
        }
        return true;
    }

    public static void reset() { TASKS.clear(); }

    private static boolean fieldMatches(String expr, int val) {
        for (String part : expr.split(",")) {
            if (part.equals("*")) return true;
            if (part.startsWith("*/")) {
                int step = Integer.parseInt(part.substring(2));
                if (step > 0 && val % step == 0) return true;
            } else if (part.contains("-")) {
                String[] r = part.split("-", 2);
                if (val >= Integer.parseInt(r[0]) && val <= Integer.parseInt(r[1])) return true;
            } else if (Integer.parseInt(part) == val) {
                return true;
            }
        }
        return false;
    }
}
