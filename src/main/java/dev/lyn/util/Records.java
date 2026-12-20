package dev.lyn.util;

import java.lang.reflect.AccessibleObject;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.*;

/**
 * Reads Java 16+ records without naming them, so Lyn still compiles and runs on Java 8 (where nothing is a record).
 * A record is data with named parts, so it counts as a map from component name to value, in the order it declares them.
 */
public final class Records {
    private static final Method IS_RECORD = method(Class.class, "isRecord");
    private static final Method COMPONENTS = method(Class.class, "getRecordComponents");

    /** Component name -> accessor per class; empty for a class that isn't a record (or that can't be read). */
    private static final ClassValue<Map<String, Method>> ACCESSORS = new ClassValue<Map<String, Method>>() {
        @Override protected Map<String, Method> computeValue(Class<?> type) { return accessors(type); }
    };

    private Records() {}

    private static Method method(Class<?> owner, String name) {
        try {
            return owner.getMethod(name);
        } catch (NoSuchMethodException olderJava) {
            return null;
        }
    }

    private static Map<String, Method> accessors(Class<?> type) {
        if (IS_RECORD == null || COMPONENTS == null) return Collections.emptyMap();
        try {
            if (!Boolean.TRUE.equals(IS_RECORD.invoke(type))) return Collections.emptyMap();
            Map<String, Method> out = new LinkedHashMap<>();
            for (Object component : (Object[]) COMPONENTS.invoke(type)) {
                String name = (String) component.getClass().getMethod("getName").invoke(component);
                Method accessor = (Method) component.getClass().getMethod("getAccessor").invoke(component);
                AccessibleObject.setAccessible(new AccessibleObject[] { accessor }, true); // a private or nested record
                out.put(name, accessor);
            }
            return out;
        } catch (ReflectiveOperationException | RuntimeException closed) {
            return Collections.emptyMap(); // a record of a module that isn't open to Lyn stays an opaque value
        }
    }

    public static boolean isRecord(Object v) {
        return v != null && !(v instanceof Map<?, ?>) && !ACCESSORS.get(v.getClass()).isEmpty();
    }

    /** The value of one component, or null when the record has none of that name. */
    public static Object get(Object record, String name) {
        Method accessor = ACCESSORS.get(record.getClass()).get(name);
        return accessor == null ? null : read(accessor, record);
    }

    /** The record's components as a new map, in the order the record declares them. */
    public static Map<String, Object> toMap(Object record) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Map.Entry<String, Method> e : ACCESSORS.get(record.getClass()).entrySet()) {
            out.put(e.getKey(), read(e.getValue(), record));
        }
        return out;
    }

    private static Object read(Method accessor, Object record) {
        try {
            return accessor.invoke(record);
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof RuntimeException) throw (RuntimeException) e.getCause();
            if (e.getCause() instanceof Error) throw (Error) e.getCause();
            throw new IllegalStateException(e.getCause());
        } catch (IllegalAccessException e) {
            throw new IllegalStateException(e);
        }
    }
}
