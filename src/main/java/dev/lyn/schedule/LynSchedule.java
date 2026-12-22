package dev.lyn.schedule;

import dev.lyn.cache.LynCache;
import dev.lyn.studio.Activity;

import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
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

        private final AtomicInteger going = new AtomicInteger();
        private volatile Activity.LastRun last;

        /** Whether a run of it goes on in this process. */
        public boolean isRunning() { return going.get() > 0; }

        /** Its last run in this process that ended, or null. */
        public Activity.LastRun lastRun() { return last; }

        /** Notes a run that another process did for this one. */
        public void ran(Activity.LastRun run) { this.last = run; }

        /** Why the scheduler can't run it: its expression can't be read. Null when it can. */
        public String problem() { return LynSchedule.problem(expression); }

        /** The next minute after {@code now} its expression matches, or null when there is none within four years. */
        public ZonedDateTime nextRun(ZonedDateTime now) { return LynSchedule.nextRun(expression, now); }
    }

    private static final List<Task> TASKS = new CopyOnWriteArrayList<>();

    private LynSchedule() {}

    public static List<Task> tasks() { return Collections.unmodifiableList(new ArrayList<>(TASKS)); }
    public static Task cron(String name, String expr, Runnable action) {
        Task t = new Task(name, expr, action);
        TASKS.add(t);
        String problem = t.problem();
        if (problem != null) System.err.println("[lyn] the scheduled task " + dev.lyn.util.LogText.line(name) + " never runs: " + dev.lyn.util.LogText.line(problem));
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
        if (problem(expression) != null) return false;
        String[] fields = expression.trim().split("\\s+");
        boolean fixedTime = !fields[0].startsWith("*") && !fields[1].startsWith("*");
        if (matchesWallClock(fields, time.toLocalDateTime())) {
            // The second pass through a repeated hour: a fixed-time entry already ran in the first one
            return !(fixedTime && inRepeatedHour(time));
        }
        return fixedTime && matchesSkippedTime(fields, time);
    }

    private static boolean matchesWallClock(String[] fields, LocalDateTime wall) {
        return fieldMatches(fields[0], wall.getMinute()) && fieldMatches(fields[1], wall.getHour()) && matchesDay(fields, wall.toLocalDate());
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

    /** The next minute after {@code now} the expression matches, or null when there is none within four years. */
    public static ZonedDateTime nextRun(String expression, ZonedDateTime now) {
        if (problem(expression) != null) return null;
        String[] fields = expression.trim().split("\\s+");
        ZonedDateTime t = now.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1), end = now.plusYears(4);
        while (!t.isAfter(end)) {
            // A day that can't match is skipped whole. The day after one that can isn't: its first minute may be the one
            // after a change of the clocks, where a task of the skipped minutes runs
            LocalDate day = t.toLocalDate();
            if (!matchesDay(fields, day) && !matchesDay(fields, day.minusDays(1))) {
                t = day.plusDays(1).atStartOfDay(t.getZone());
            } else {
                if (matches(expression, t)) return t;
                t = t.plusMinutes(1);
            }
        }
        return null;
    }

    public static List<Task> dueTasks(ZonedDateTime time) {
        return TASKS.stream().filter(t -> matches(t.expression(), time)).collect(Collectors.toList());
    }

    public static List<String> runDue() { return runDue(ZonedDateTime.now()); }

    /**
     * Runs the tasks that are due, each also when one before it failed. What the first of those threw is thrown when all
     * have run, with that of the others as its suppressed ones.
     */
    public static List<String> runDue(ZonedDateTime time) {
        List<String> ran = new ArrayList<>();
        Throwable failed = null;
        for (Task t : dueTasks(time)) {
            try {
                if (runLocked(t, time)) ran.add(t.name());
            } catch (Throwable e) {
                if (failed == null) failed = e;
                else if (failed != e) failed.addSuppressed(e);
            }
        }
        if (failed instanceof Error) throw (Error) failed;
        if (failed instanceof RuntimeException) throw (RuntimeException) failed;
        if (failed != null) throw new RuntimeException(failed); // (Kotlin or Lombok code can throw any)
        return ran;
    }

    /**
     * Runs one task once, now, whatever its expression says: for Studio's Run now. Its {@link Task#withoutOverlapping}
     * lock is taken as the scheduler takes it; {@link Task#onOneServer} isn't asked, and the scheduler still runs the task
     * when it is due. False when it wasn't run because it is still running; what the task throws comes out.
     */
    public static boolean runNow(Task t) { return runUnlessGoing(t, () -> { }); }

    /** {@link #runNow(Task)}, with {@code starts} called when it may run and has its lock against overlapping, if it takes one. */
    public static boolean runNow(Task t, Runnable starts) { return runUnlessGoing(t, starts); }

    /** Gives back the lock of a task whose process ended while it ran: nobody else will before it expires. */
    public static void endedBadly(Task t) {
        LynCache.Store store = LynCache.store();
        if (!t.overlaps() && store.shared()) store.forget("lyn:schedule:running:" + lockName(t));
    }

    private static volatile boolean warnedUnshared;

    /** Runs t unless one of its locks (LynCache.store().add) is taken; true when it ran. */
    private static boolean runLocked(Task t, ZonedDateTime time) {
        LynCache.Store store = LynCache.store();
        if (t.runsOnOneServer() && !store.shared() && !warnedUnshared) {
            warnedUnshared = true;
            System.err.println("[lyn] onOneServer() needs a shared LynCache store (FileStore on a shared disk, or RedisStore): "
                + "with the in-memory store each process decides alone");
        }
        if (t.runsOnOneServer()) {
            String minute = time.withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime().withSecond(0).withNano(0).toString();
            if (!store.add("lyn:schedule:ran:" + lockName(t) + ":" + minute, 1, 3600)) return false;
        }
        return runUnlessGoing(t, () -> { });
    }

    private static boolean runUnlessGoing(Task t, Runnable starts) {
        LynCache.Store store = LynCache.store();
        String running = "lyn:schedule:running:" + lockName(t);
        if (!t.overlaps() && !store.add(running, 1, t.overlapMinutes * 60)) return false;
        try {
            starts.run();
            noted(t);
        } finally {
            if (!t.overlaps()) store.forget(running);
        }
        return true;
    }

    /** Names needn't be unique: the second task of a name has locks of its own. */
    private static String lockName(Task t) {
        int same = 0;
        for (Task other : TASKS) {
            if (other == t) break;
            if (Objects.equals(other.name(), t.name())) same++;
        }
        return same == 0 ? t.name() : t.name() + "#" + (same + 1);
    }

    /** The keys Studio's {@link Activity} knows the tasks by, in their order. */
    public static List<String> keys(List<Task> tasks) {
        List<String> names = new ArrayList<>();
        for (Task t : tasks) names.add(t.name());
        return Activity.taskKeys(names);
    }

    /** Runs the task, and notes for Studio that it runs and how it ended. */
    private static void noted(Task t) {
        List<Task> tasks = tasks();
        int at = tasks.indexOf(t);
        Activity store = at < 0 ? null : Activity.keeping();
        Activity.Run run = store == null ? null : store.runStarted(keys(tasks).get(at));
        long started = Activity.now(), t0 = System.nanoTime();
        Throwable failed = null;
        t.going.incrementAndGet();
        try {
            t.action().run();
        } catch (Throwable e) {
            failed = e;
            throw e;
        } finally {
            t.last = Activity.LastRun.ended(started, System.nanoTime() - t0, failed);
            t.going.decrementAndGet();
            if (run != null) run.ended(t.last, keys(tasks()));
        }
    }

    public static void reset() { TASKS.clear(); }

    private static final String[] FIELDS = { "minute", "hour", "day of the month", "month", "day of the week" };
    private static final int[] FIRST = { 0, 0, 1, 1, 0 }, LAST = { 59, 23, 31, 12, 7 };
    /** {@code *}, a number or a range, with a step after {@code *} or a range. */
    private static final Pattern PART = Pattern.compile("(?:\\*|(\\d{1,9})(?:-(\\d{1,9}))?)(?:/(\\d{1,9}))?");

    /**
     * Why an expression can't be read, or null. It has five fields (minute, hour, day of the month, month, day of the
     * week: 0 and 7 are Sunday), each {@code *}, a number, a range (1-5), a step (*&#47;10, 8-18/2), or several of them
     * with commas. Names (MON, JAN) and @daily aren't read.
     */
    public static String problem(String expression) {
        String[] fields = expression == null ? new String[0] : expression.trim().split("\\s+");
        if (fields.length != 5) return "\"" + expression + "\" isn't five fields (minute, hour, day of the month, month, day of the week)";
        for (int i = 0; i < 5; i++) {
            for (String part : fields[i].split(",", -1)) {
                Matcher m = PART.matcher(part);
                if (!m.matches() || (m.group(3) != null && m.group(1) != null && m.group(2) == null)) return "the " + FIELDS[i] + " \"" + part + "\" can't be read";
                for (int g = 1; g <= 2; g++) {
                    if (m.group(g) == null) continue;
                    int n = Integer.parseInt(m.group(g));
                    if (n < FIRST[i] || n > LAST[i]) return "the " + FIELDS[i] + " " + n + " isn't between " + FIRST[i] + " and " + LAST[i];
                }
                if (m.group(2) != null && Integer.parseInt(m.group(1)) > Integer.parseInt(m.group(2))) return "the " + FIELDS[i] + " " + part + " ends before it starts";
                if (m.group(3) != null && Integer.parseInt(m.group(3)) == 0) return "the " + FIELDS[i] + " " + part + " has the step 0";
            }
        }
        return null;
    }

    private static boolean matchesDay(String[] fields, LocalDate day) {
        int dow = day.getDayOfWeek().getValue() % 7;
        return fieldMatches(fields[2], day.getDayOfMonth()) && fieldMatches(fields[3], day.getMonthValue())
            && (fieldMatches(fields[4], dow) || dow == 0 && fieldMatches(fields[4], 7));
    }

    /** Of an expression that {@link #problem} finds nothing wrong with. */
    private static boolean fieldMatches(String field, int val) {
        for (String part : field.split(",")) {
            Matcher m = PART.matcher(part);
            if (!m.matches()) return false;
            int step = m.group(3) == null ? 1 : Integer.parseInt(m.group(3));
            if (m.group(1) == null) {
                if (val % step == 0) return true;
                continue;
            }
            int from = Integer.parseInt(m.group(1)), to = m.group(2) == null ? from : Integer.parseInt(m.group(2));
            if (val >= from && val <= to && (val - from) % step == 0) return true;
        }
        return false;
    }
}
