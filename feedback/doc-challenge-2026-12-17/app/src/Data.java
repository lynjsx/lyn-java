package app;
import java.util.*;

/** Deterministic data sets for the challenge app. */
public class Data {
    private static List<Map<String, Object>> ROWS;
    private static final String[] CITIES = {"London", "Zürich", "القاهرة", "東京", "São Paulo", "Ångström", "naïve", "Reykjavík"};
    private static final String[] NAMES = {"Ada", "Grace", "Alan", "Édouard", "Ωmega", "zoë", "Émile", "bob", "Bob", "שלום", "👩‍💻 dev", "éclair"};

    public static synchronized List<Map<String, Object>> rows() {
        if (ROWS != null) return ROWS;
        List<Map<String, Object>> out = new ArrayList<>();
        long seed = 42;
        for (int i = 1; i <= 10000; i++) {
            seed = (seed * 6364136223846793005L + 1442695040888963407L);
            int r = (int) ((seed >>> 33) % 100000);
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", i);
            m.put("name", NAMES[r % NAMES.length] + " " + i);
            m.put("city", CITIES[(r / 7) % CITIES.length]);
            m.put("amount", (r % 20000 - 10000) / 100.0);
            m.put("qty", r % 50);
            m.put("big", 9007199254740993L + i);
            out.add(m);
        }
        ROWS = out;
        return out;
    }

    /** Server-side filter + sort + paginate. */
    public static Map<String, Object> query(String q, String sortKey, boolean desc, int page, int per) {
        String needle = q == null ? "" : q.toLowerCase(Locale.ROOT);
        List<Map<String, Object>> hits = new ArrayList<>();
        for (Map<String, Object> r : rows()) {
            if (needle.isEmpty()
                    || String.valueOf(r.get("name")).toLowerCase(Locale.ROOT).contains(needle)
                    || String.valueOf(r.get("city")).toLowerCase(Locale.ROOT).contains(needle)) {
                hits.add(r);
            }
        }
        final String key = (sortKey == null || sortKey.isEmpty()) ? "id" : sortKey;
        Comparator<Map<String, Object>> cmp = (a, b) -> {
            Object x = a.get(key), y = b.get(key);
            if (x instanceof Number && y instanceof Number) {
                return Double.compare(((Number) x).doubleValue(), ((Number) y).doubleValue());
            }
            return String.valueOf(x).compareToIgnoreCase(String.valueOf(y));
        };
        hits.sort(desc ? cmp.reversed() : cmp);
        int total = hits.size();
        if (per < 1) per = 1;
        if (per > 10000) per = 10000;
        int pages = Math.max(1, (total + per - 1) / per);
        if (page < 1) page = 1;
        if (page > pages) page = pages;
        int from = (page - 1) * per;
        int to = Math.min(total, from + per);
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("total", total);
        res.put("page", page);
        res.put("pages", pages);
        res.put("rows", new ArrayList<>(hits.subList(from, to)));
        return res;
    }

    /** A spine of `depth` nodes, each with `fan` leaves: depth=50, fan=39 gives 2000 nodes. */
    public static Map<String, Object> tree(int depth, int fan) {
        Map<String, Object> root = null;
        Map<String, Object> child = null;
        for (int d = depth; d >= 1; d--) {
            Map<String, Object> n = new LinkedHashMap<>();
            n.put("label", "n" + d);
            List<Object> kids = new ArrayList<>();
            for (int f = 0; f < fan; f++) {
                Map<String, Object> leaf = new LinkedHashMap<>();
                leaf.put("label", "n" + d + "." + f);
                leaf.put("children", new ArrayList<>());
                kids.add(leaf);
            }
            if (child != null) kids.add(child);
            n.put("children", kids);
            child = n;
            root = n;
        }
        return root;
    }

    public static int countNodes(Map<String, Object> n) {
        int c = 1;
        for (Object k : (List<?>) n.get("children")) c += countNodes((Map<String, Object>) k);
        return c;
    }
}
