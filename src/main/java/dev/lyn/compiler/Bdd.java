package dev.lyn.compiler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Boolean formulas as binary decision diagrams: equal formulas are the same number. {@link Flow} writes the ways through
 * a component with them, over what state decides (atoms) and what the server decided (flags).
 *
 * <p>There is room for {@link #LIMIT} nodes; an operation that needs more returns {@link #FULL}.
 */
final class Bdd {
    static final int FALSE = 0, TRUE = 1, FULL = -1;
    static final int LIMIT = 60_000;

    private int[] var = new int[256], high = new int[256], low = new int[256];
    private int size = 2;
    private final Map<Long, Map<Integer, Integer>> nodes = new HashMap<>();
    private final Map<Long, Integer> ands = new HashMap<>();
    private final Map<Integer, Integer> nots = new HashMap<>(), drops = new HashMap<>();
    /** The flag of each variable, null for an atom. */
    private final List<Flow.Flag> flags = new ArrayList<>();

    Bdd() { var[FALSE] = var[TRUE] = Integer.MAX_VALUE; }

    /** A new variable: the server's flag, or with null something only the browser knows. */
    int variable(Flow.Flag flag) {
        flags.add(flag);
        return node(flags.size() - 1, TRUE, FALSE);
    }

    Flow.Flag flag(int f) { return flags.get(var[f]); }
    int high(int f) { return high[f]; }
    int low(int f) { return low[f]; }

    private int node(int v, int h, int l) {
        if (h == FULL || l == FULL) return FULL;
        if (h == l) return h;
        Map<Integer, Integer> at = nodes.computeIfAbsent(((long) v << 32) | h, k -> new HashMap<>(2));
        Integer known = at.get(l);
        if (known != null) return known;
        if (size >= LIMIT) return FULL;
        if (size == var.length) {
            var = Arrays.copyOf(var, size * 2);
            high = Arrays.copyOf(high, size * 2);
            low = Arrays.copyOf(low, size * 2);
        }
        var[size] = v;
        high[size] = h;
        low[size] = l;
        at.put(l, size);
        return size++;
    }

    int not(int f) {
        if (f == FULL) return FULL;
        if (f <= TRUE) return f == TRUE ? FALSE : TRUE;
        Integer known = nots.get(f);
        if (known == null) nots.put(f, known = node(var[f], not(high[f]), not(low[f])));
        return known;
    }

    int and(int f, int g) {
        if (f == FALSE || g == FALSE) return FALSE;
        if (f == FULL || g == FULL) return FULL;
        if (f == TRUE || f == g) return g;
        if (g == TRUE) return f;
        if (f > g) { int x = f; f = g; g = x; }
        long key = ((long) f << 32) | g;
        Integer known = ands.get(key);
        if (known != null) return known;
        int v = Math.min(var[f], var[g]);
        int h = and(var[f] == v ? high[f] : f, var[g] == v ? high[g] : g);
        int out = node(v, h, h == FULL ? FULL : and(var[f] == v ? low[f] : f, var[g] == v ? low[g] : g));
        ands.put(key, out);
        return out;
    }

    int or(int f, int g) { return f == TRUE || g == TRUE ? TRUE : not(and(not(f), not(g))); }

    /** Whether f can be true, as far as the flags say: for some values of the atoms. */
    int server(int f) {
        if (f <= TRUE) return f;
        Integer known = drops.get(f);
        if (known != null) return known;
        int h = server(high[f]), l = h == TRUE && flags.get(var[f]) == null ? TRUE : server(low[f]);
        int out = flags.get(var[f]) == null ? or(h, l) : node(var[f], h, l);
        drops.put(f, out);
        return out;
    }
}
