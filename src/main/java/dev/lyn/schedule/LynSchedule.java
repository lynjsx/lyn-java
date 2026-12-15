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

        public Task(String name, String expression, Runnable action) {
            this.name = name;
            this.expression = expression;
            this.action = action;
        }

        public String name() { return name; }
        public String expression() { return expression; }
        public Runnable action() { return action; }
    }

    private static final List<Task> TASKS = new CopyOnWriteArrayList<>();

    private LynSchedule() {}

    public static List<Task> tasks() { return Collections.unmodifiableList(new ArrayList<>(TASKS)); }
    public static void cron(String name, String expr, Runnable action) { TASKS.add(new Task(name, expr, action)); }
    public static void everyMinute(String name, Runnable action) { cron(name, "* * * * *", action); }
    public static void everyFiveMinutes(String name, Runnable action) { cron(name, "*/5 * * * *", action); }
    public static void hourly(String name, int minute, Runnable action) { cron(name, minute + " * * * *", action); }

    public static void dailyAt(String name, String hhmm, Runnable action) {
        String[] p = hhmm.split(":", 2);
        cron(name, Integer.parseInt(p[1]) + " " + Integer.parseInt(p[0]) + " * * *", action);
    }

    public static void weekly(String name, int dayOfWeek, String hhmm, Runnable action) {
        String[] p = hhmm.split(":", 2);
        cron(name, Integer.parseInt(p[1]) + " " + Integer.parseInt(p[0]) + " * * " + dayOfWeek, action);
    }

    public static boolean matches(String expression, ZonedDateTime time) {
        String[] fields = expression.trim().split("\\s+");
        if (fields.length != 5) return false;
        int dow = time.getDayOfWeek().getValue() % 7;
        int[] vals = { time.getMinute(), time.getHour(), time.getDayOfMonth(), time.getMonthValue(), dow };
        for (int i = 0; i < 5; i++) {
            if (!fieldMatches(fields[i], vals[i])) return false;
        }
        return true;
    }

    public static List<Task> dueTasks(ZonedDateTime time) {
        return TASKS.stream().filter(t -> matches(t.expression(), time)).collect(Collectors.toList());
    }

    public static List<String> runDue() { return runDue(ZonedDateTime.now()); }

    public static List<String> runDue(ZonedDateTime time) {
        List<String> ran = new ArrayList<>();
        for (Task t : dueTasks(time)) {
            t.action().run();
            ran.add(t.name());
        }
        return ran;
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
