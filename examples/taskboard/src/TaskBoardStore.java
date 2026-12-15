package dev.lyn.compiled;

import dev.lyn.util.Java8;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/** Thread-safe in-memory store for the TaskBoard showcase (Java 8+ compatible). */
public final class TaskBoardStore {
    private static final List<Map<String, Object>> TASKS = new ArrayList<>();
    private static final List<Map<String, Object>> UPLOADS = new ArrayList<>();
    private static final AtomicInteger SEQ = new AtomicInteger(4);

    static {
        reset();
    }

    private TaskBoardStore() {}

    public static synchronized void reset() {
        TASKS.clear();
        UPLOADS.clear();
        SEQ.set(4);
        TASKS.add(Java8.linkedMap("id", "t1", "title", "Design .lynj JSX parser", "col", "done", "priority", "high"));
        TASKS.add(Java8.linkedMap("id", "t2", "title", "Ship Java 8 to Java 27 bytecode", "col", "doing", "priority", "high"));
        TASKS.add(Java8.linkedMap("id", "t3", "title", "Add live() SSE + ETag hub", "col", "doing", "priority", "medium"));
        TASKS.add(Java8.linkedMap("id", "t4", "title", "Test HTML5 Drag and Drop", "col", "todo", "priority", "low"));
    }

    public static synchronized List<Map<String, Object>> list() {
        List<Map<String, Object>> copy = new ArrayList<>(TASKS.size());
        for (Map<String, Object> t : TASKS) copy.add(new LinkedHashMap<>(t));
        return copy;
    }

    public static synchronized Map<String, Object> create(String title, String priority) {
        String id = "t" + SEQ.incrementAndGet();
        String prio = (priority == null || priority.isEmpty()) ? "medium" : priority;
        Map<String, Object> task = Java8.linkedMap("id", id, "title", title, "col", "todo", "priority", prio);
        TASKS.add(task);
        return new LinkedHashMap<>(task);
    }

    public static synchronized Map<String, Object> move(String id, String col) {
        for (Map<String, Object> t : TASKS) {
            if (id.equals(t.get("id"))) {
                t.put("col", col);
                return new LinkedHashMap<>(t);
            }
        }
        return null;
    }

    public static synchronized boolean remove(String id) {
        Iterator<Map<String, Object>> it = TASKS.iterator();
        while (it.hasNext()) {
            if (id.equals(it.next().get("id"))) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    public static synchronized Map<String, Object> recordUpload(String filename, int size, String contentType) {
        Map<String, Object> rec = Java8.linkedMap(
            "id", "up_" + (UPLOADS.size() + 1),
            "filename", filename,
            "size", size,
            "contentType", contentType
        );
        UPLOADS.add(rec);
        return rec;
    }

    public static synchronized Map<String, Object> stats() {
        int todo = 0, doing = 0, done = 0;
        for (Map<String, Object> t : TASKS) {
            String c = String.valueOf(t.get("col"));
            if ("todo".equals(c)) todo++;
            else if ("doing".equals(c)) doing++;
            else if ("done".equals(c)) done++;
        }
        return Java8.linkedMap(
            "total", TASKS.size(),
            "todo", todo,
            "doing", doing,
            "done", done,
            "uploads", UPLOADS.size()
        );
    }
}
