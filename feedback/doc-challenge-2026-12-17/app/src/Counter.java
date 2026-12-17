package app;

import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public class Counter {
    public static final AtomicInteger VALUE = new AtomicInteger();
    public static final List<String> LOG = Collections.synchronizedList(new ArrayList<>());
    public static final Map<String, Integer> TOKENS = Collections.synchronizedMap(new LinkedHashMap<>());
}
