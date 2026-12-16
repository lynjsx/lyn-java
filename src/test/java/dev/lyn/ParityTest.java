package dev.lyn;

import dev.lyn.compiler.JavaToJs;
import dev.lyn.json.LynJson;
import dev.lyn.runtime.BrowserRuntime;
import dev.lyn.util.Java8;

import javax.tools.*;
import java.io.File;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/**
 * Differential test: the same fixtures run by Java on the server and, in Node, by the browser runtime (runtime/dist
 * lyn.js and the java.js helpers a page gets). Results are compared with each map key's type and place and each
 * number's int/double kind kept (JSON would hide all three).
 *
 * <ul>
 *   <li>Expressions: each is compiled by javac in a LynBase subclass, and by JavaToJs for the browser.</li>
 *   <li>Maps in state: a map the server built (LinkedHashMap, HashMap, TreeMap) goes to the browser as JSON, is
 *   changed there through state's proxy and through __pe.php.setKey/delKey, and comes back as JSON, against the same
 *   changes on a LinkedHashMap.</li>
 *   <li>Known differences: what JavaScript can't tell apart (an integral double is an int; Java's int arithmetic),
 *   pinned as they are and documented in docs/browser-stdlib.md ("Java in the browser").</li>
 * </ul>
 *
 * {@code -Dlyn.parity.report=1} prints the mismatches instead of failing, and {@code -Dlyn.parity.dist=<dir>} runs
 * another runtime build (both for comparing with an older runtime).
 */
public final class ParityTest {
    private static int assertions = 0;

    /** Java expressions over literals, as .lynj code writes them; LynBase's helpers in scope. */
    private static final String[] EXPRESSIONS = {
        // Key order: a LinkedHashMap keeps insertion order; a JS object lists integer-like keys first
        "mapOf(\"b\", 1, \"10\", 2, \"2\", 3)",
        "mapOf(\"z\", 1, \"a\", 2)",
        "mapOf(10, \"x\", 2, \"y\", \"k\", \"z\")",
        "mapOf(\"1\", \"a\", \"0\", \"b\")",
        "mapOf(\"b\", 1, \"-1\", 2, \"01\", 3, \"1.0\", 4)",
        "mapOf(\"4294967295\", 1, \"5\", 2)",
        "mapOf(\"a\", 1, \"10\", 2, \"a\", 3)",
        "mapOf(\"__proto__\", 1, \"x\", 2)",
        "mapOf(\"outer\", mapOf(\"9\", 1, \"x\", 2), \"3\", listOf(mapOf(\"2\", \"b\", \"1\", \"a\")))",
        "keys(mapOf(\"b\", 1, \"10\", 2, \"2\", 3))",
        "values(mapOf(\"b\", 1, \"10\", 2, \"2\", 3))",
        "size(mapOf(\"a\", 1, \"1\", 2))",
        "withKey(mapOf(\"b\", 1, \"10\", 2), \"2\", 3)",
        "withKey(mapOf(\"b\", 1, \"10\", 2, \"2\", 3), \"10\", 9)",
        "withKey(withKey(mapOf(), \"5\", 1), \"3\", 2)",
        "withKey(mapOf(\"a\", 1), 7, 2)",
        "new LinkedHashMap<String, Object>(mapOf(\"b\", 1, \"10\", 2))",
        "new TreeMap<String, Object>(mapOf(\"b\", 1, \"10\", 2, \"2\", 3, \"B\", 4))",
        // Key types: mapOf's keys are String.valueOf of what is given, computed or literal
        "mapOf(\"a\", 1, 3 + 4, \"x\")",
        "mapOf(upper(\"k\"), 1, \"2\", 2)",
        "mapOf(1.5, \"a\", 2.0, \"b\", 3L, \"c\")",
        "mapOf(true, 1, null, 2, 'c', 3)",
        "mapOf(listOf(1, 2), \"list key\")",
        "get(mapOf(\"10\", \"x\"), 10)",
        "get(mapOf(\"a\", null), \"a\", \"fallback\")",
        "get(mapOf(\"a\", 1), \"toString\")",
        "get(mapOf(\"a\", 1), \"__proto__\")",
        "get(listOf(5, 6), \"1\")",
        "get(listOf(5, 6), 1)",
        "get(listOf(5, 6), 9, \"none\")",
        "get(\"abc\", 0)",
        // Equality: Objects.equals, then String.valueOf
        "eq(mapOf(\"a\", 1, \"b\", 2), mapOf(\"b\", 2, \"a\", 1))",
        "eq(mapOf(\"a\", 1), mapOf(\"b\", 2))",
        "eq(listOf(1, listOf(2)), listOf(listOf(1), 2))",
        "eq(listOf(1, 2), listOf(\"1\", \"2\"))",
        "listOf(eq(1, \"1\"), eq(true, \"true\"), eq(null, null), eq(null, \"\"), eq(\"a\", \"A\"), eq(1.5, \"1.5\"))",
        "ne(mapOf(\"a\", 1), mapOf(\"a\", 2))",
        "without(listOf(mapOf(\"a\", 1), mapOf(\"b\", 2)), mapOf(\"a\", 1))",
        "contains(listOf(listOf(1)), listOf(1))",
        "contains(listOf(1, 2), \"1\")",
        // String.valueOf
        "str(listOf(1, \"a\", null))",
        "str(mapOf(\"b\", 1, \"10\", 2))",
        "str(0.1 + 0.2)",
        "str(1.5e-4)",
        "str(12345678.5)",
        "str(1e21)",
        "str(-0.0)",
        "listOf(str(0.0 / 0.0), str(1.0 / 0), str(-1.0 / 0))",
        "join(\"-\", listOf(1, null, listOf(2, 3), 0.5))",
        // Numbers from strings: Double.parseDouble's grammar
        "num(\"0x10\")",
        "num(\"1.5d\")",
        "num(true)",
        "num(\" 12 \")",
        "num(\"NaN\")",
        "num(\"-Infinity\")",
        "num(\"1e3\")",
        "num(\"\")",
        "toInt(\"3e9\")",
        "toInt(-2.7)",
        "toInt(\"NaN\")",
        "ceilDiv(\"7\", 2)",
        "range(\"2\", 4.9)",
        "slice(listOf(1, 2, 3), \"1\", null)",
        "listOf(min(listOf(3, \"1\", 2)), max(), sum(listOf(1, 2.5)))",
        // Strings
        "trim(\"\\u00a0x\\u00a0\")",
        "trim(\"\\u0001x \")",
        "sort(listOf(\"b\", \"B\", \"a\", \"10\", \"9\", \"\\u00e9\"))",
        "sort(listOf(10, 9, 1))",
        "map(sortBy(listOf(mapOf(\"n\", \"0x10\"), mapOf(\"n\", \"9\")), \"n\", false), x -> get(x, \"n\"))",
        "map(sortBy(listOf(mapOf(\"n\", 2), mapOf(\"n\", \"1.5d\"), mapOf(\"n\", null)), \"n\", false), x -> get(x, \"n\"))",
        // Truthiness
        "listOf(truthy(\"0\"), truthy(0.0), truthy(listOf()), truthy(\"\"), truthy(null), truthy(-0.0), truthy(mapOf()), truthy(\"false\"))",
        // Numeric coercion that agrees
        "listOf(1 + 2.5, \"a\" + 1, \"x\" + null, \"x\" + true, 10 % 3, -7 % 3, 0.5 * 4)",
    };

    /** Expressions whose results differ in a way JavaScript can't avoid: {expr, Java's result, the browser's}. */
    private static final String[][] KNOWN_DIFFERENCES = {
        // A whole-number double is a JS number like an int: JSON gives the browser 2 for Java's 2.0
        {"str(2.0)", "str:\"2.0\"", "str:\"2\""},
        {"\"n=\" + 1.0", "str:\"n=1.0\"", "str:\"n=1\""},
        {"eq(1, 1.0)", "bool:false", "bool:true"},
        // Java's int arithmetic: / of two ints truncates, and ints wrap around
        {"7 / 2", "int:3", "double:3.5"},
        {"2147483647 + 1", "int:-2147483648", "int:2147483648"},
        // String concatenation of a collection is JavaScript's (str(...) writes Java's)
        {"\"x\" + listOf(1, 2)", "str:\"x[1, 2]\"", "str:\"x1,2\""},
        // A HashMap lists its keys in hash order; the browser keeps the order they were added in
        {"new HashMap<String, Object>(mapOf(\"b\", 1, \"a\", 2))", "{str:\"a\"=int:2,str:\"b\"=int:1}", "{str:\"b\"=int:1,str:\"a\"=int:2}"},
        // A long past 2^53 loses its last digits as a JS number
        {"9007199254740993L", "int:9007199254740993", "int:9007199254740992"},
    };

    /**
     * Maps the server puts in state, then the same changes made on both sides: {"put", key, int} or {"remove", key}.
     * Each map goes to the browser under "m" in a state object, as ComponentContext writes it.
     */
    private static final class StateCase {
        final String name;
        final Map<?, ?> server;
        final Object[][] ops;
        StateCase(String name, Map<?, ?> server, Object[][] ops) { this.name = name; this.server = server; this.ops = ops; }
    }

    private static List<StateCase> stateCases() {
        List<StateCase> out = new ArrayList<>();
        Map<String, Object> linked = new LinkedHashMap<>();
        linked.put("b", 1); linked.put("10", 2); linked.put("2", 3);
        out.add(new StateCase("LinkedHashMap b, 10, 2", linked, new Object[][] {}));
        out.add(new StateCase("LinkedHashMap: new integer key goes last", linked, new Object[][] {{"put", "1", 4}, {"put", "c", 5}}));

        Map<String, Object> readd = new LinkedHashMap<>();
        readd.put("a", 1); readd.put("5", 2); readd.put("b", 3); readd.put("1", 4);
        out.add(new StateCase("remove and re-add moves the key last; a put on a key keeps its place", readd,
            new Object[][] {{"remove", "5"}, {"put", "5", 9}, {"put", "a", 7}, {"put", "0", 1}}));
        out.add(new StateCase("remove every key, add them back the other way", readd,
            new Object[][] {{"remove", "a"}, {"remove", "5"}, {"remove", "b"}, {"remove", "1"}, {"put", "1", 1}, {"put", "b", 2}, {"put", "5", 3}, {"put", "a", 4}}));

        Map<Integer, String> hash = new HashMap<>();
        hash.put(30, "x"); hash.put(1, "y"); hash.put(17, "z"); hash.put(2, "w");
        out.add(new StateCase("HashMap<Integer, String>: the order the server wrote", hash, new Object[][] {{"put", "16", 0}}));

        Map<String, Object> tree = new TreeMap<>(Collections.reverseOrder());
        tree.put("1", 1); tree.put("3", 3); tree.put("2", 2); tree.put("a", 0);
        out.add(new StateCase("TreeMap in reverse order", tree, new Object[][] {}));

        Map<String, Object> nested = new LinkedHashMap<>();
        Map<String, Object> inner = new LinkedHashMap<>();
        inner.put("b", 1); inner.put("0", 2);
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("2", "x"); row.put("1", "y");
        nested.put("9", inner); nested.put("list", Java8.listOf(row, Java8.listOf(1, 2))); nested.put("3", null);
        out.add(new StateCase("Nested maps and lists", nested, new Object[][] {{"remove", "9"}, {"put", "9", 1}}));

        Map<String, Object> odd = new LinkedHashMap<>();
        odd.put("4294967295", 1); odd.put("4294967294", 2); odd.put("01", 3); odd.put("-1", 4); odd.put("1", 5);
        odd.put("\u0000x", 6); odd.put("\u00001", 7); odd.put("", 8); odd.put("1 ", 9);
        out.add(new StateCase("Keys JS files among integers, and ones it doesn't", odd, new Object[][] {{"remove", "1"}, {"put", "1", 10}}));

        Map<String, Object> proto = new LinkedHashMap<>();
        proto.put("__proto__", Java8.linkedMap("x", 1)); proto.put("2", 1);
        out.add(new StateCase("__proto__ is a key like any other", proto, new Object[][] {{"put", "constructor", 1}, {"put", "0", 2}}));

        Map<String, Object> many = new LinkedHashMap<>();
        for (int i = 19; i >= 0; i--) many.put(String.valueOf(i), i);
        many.put("a", -1);
        out.add(new StateCase("Twenty integer keys, descending", many, new Object[][] {{"remove", "10"}, {"put", "10", 10}, {"put", "20", 20}}));

        Map<String, Object> big = new LinkedHashMap<>();
        Random rnd = new Random(7);
        List<Integer> ids = new ArrayList<>();
        for (int i = 0; i < 2000; i++) ids.add(i * 3);
        Collections.shuffle(ids, rnd);
        for (int id : ids) big.put(String.valueOf(id), Java8.linkedMap("id", id, "name", "n" + id));
        out.add(new StateCase("2000 integer keys in random order", big, new Object[][] {{"remove", String.valueOf(ids.get(0))}, {"put", String.valueOf(ids.get(0)), 0}}));
        return out;
    }

    public static void main(String[] args) throws Exception {
        int n = runAll();
        System.out.println("ParityTest PASSED (" + n + " assertions)!");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        boolean report = "1".equals(System.getProperty("lyn.parity.report"));
        String distProp = System.getProperty("lyn.parity.dist");
        Path dist = Paths.get(distProp != null ? distProp : "runtime/dist").toAbsolutePath().normalize();
        BrowserRuntime.setDistDir(dist);

        List<String> exprs = new ArrayList<>(Arrays.asList(EXPRESSIONS));
        for (String[] k : KNOWN_DIFFERENCES) exprs.add(k[0]);
        List<String> javaDumps = javaResults(exprs);

        // The browser: each expression as JavaToJs compiles it, with the helpers a page using them gets
        JavaToJs j2j = new JavaToJs(Collections.<dev.lyn.compiler.JsxAst.JsxNode>emptyList(), Collections.<String>emptySet(),
            Collections.<String, String>emptyMap(), Collections.<String>emptySet(), Collections.<String, Integer>emptyMap(),
            Collections.<String>emptySet());
        List<String> jsExprs = new ArrayList<>();
        for (String e : exprs) {
            try {
                jsExprs.add(j2j.emitExpr(e));
            } catch (RuntimeException ex) {
                jsExprs.add("(() => { throw new Error(" + LynJson.quote("compile: " + ex.getMessage()) + "); })()");
            }
        }
        Set<String> used = new LinkedHashSet<>(j2j.usedJv());
        used.addAll(Arrays.asList("str", "eq", "ne", "contains", "without", "get", "keys", "values", "copyMap", "sortedMap", "withKey", "size"));

        List<StateCase> states = stateCases();
        List<String> stateJson = new ArrayList<>();
        List<Object> stateOps = new ArrayList<>();
        for (StateCase c : states) {
            stateJson.add(LynJson.stringify(Java8.linkedMap("state", Java8.linkedMap("m", c.server), "props", new LinkedHashMap<>())));
            List<Object> ops = new ArrayList<>();
            for (Object[] op : c.ops) ops.add(Arrays.asList(op));
            stateOps.add(ops);
        }

        String script = String.join("\n",
            "global.window = global;",
            "global.document = { readyState: 'complete', querySelectorAll: () => [], querySelector: () => null };",
            "require(" + LynJson.quote(dist.resolve("lyn.js").toString()) + ");",
            BrowserRuntime.emitJavaHelpers(used),
            "const php = __pe.php;",
            "const ownKeys = php.ownKeys || Object.keys;",
            "const parseJson = php.parseJson || JSON.parse;",
            "const toJson = php.json || JSON.stringify;",
            "let reactive;",
            "__lyn.extend('parity', (rt) => { reactive = rt.reactive; return {}; });",
            "const q = (s) => JSON.stringify(s);",
            "function dump(v) {",
            "  if (v === null || v === undefined) return 'null';",
            "  if (typeof v === 'boolean') return 'bool:' + v;",
            "  if (typeof v === 'number') return Number.isInteger(v) && !Object.is(v, -0) && Math.abs(v) < 9223372036854775808 ? 'int:' + BigInt(v) : 'double:' + php.strval(v);",
            "  if (typeof v === 'string') return 'str:' + q(v);",
            "  if (typeof v === 'function') return 'fn';",
            "  if (Array.isArray(v)) return '[' + v.map(dump).join(',') + ']';",
            "  const proto = Object.getPrototypeOf(v);",
            "  if (proto !== Object.prototype && proto !== null) return 'obj:' + (v.constructor && v.constructor.name);",
            "  return '{' + ownKeys(v).map((k) => 'str:' + q(k) + '=' + dump(v[k])).join(',') + '}';",
            "}",
            "function run(fn) { try { return dump(fn()); } catch (e) { return 'threw: ' + (e && e.message); } }",
            "const exprs = " + LynJson.stringify(jsExprs) + ";",
            "const out = { exprs: exprs.map((js) => run(() => new Function('return (' + js + ');')())), states: [] };",
            "const texts = " + LynJson.stringify(stateJson) + ";",
            "const opsList = " + LynJson.stringify(stateOps) + ";",
            "texts.forEach((text, i) => {",
            "  const res = {};",
            "  try {",
            "    // As an island gets it: parsed, in state's proxy, changed by handlers, sent back to the server",
            "    const initial = parseJson(text);",
            "    const st = reactive(initial.state, () => {}, () => {});",
            "    res.parsed = dump(st.m);",
            "    for (const [op, k, v] of opsList[i]) { if (op === 'put') st.m[k] = v; else delete st.m[k]; }",
            "    res.proxy = dump(st.m);",
            "    res.proxyJson = toJson(st.m);",
            "    // And without the proxy, as the other runtime modules change maps",
            "    const plain = parseJson(text).state.m;",
            "    for (const [op, k, v] of opsList[i]) { if (op === 'put') (php.setKey ? php.setKey(plain, k, v) : (plain[k] = v)); else (php.delKey ? php.delKey(plain, k) : delete plain[k]); }",
            "    res.plain = dump(plain);",
            "    res.plainJson = toJson(plain);",
            "    res.copy = dump(php.copy(st.m));",
            "    res.keys = run(() => __pe.jv.keys ? __pe.jv.keys(st.m) : Object.keys(st.m));",
            "  } catch (e) { res.error = String(e && e.stack); }",
            "  out.states.push(res);",
            "});",
            "// Objects that aren't data (elements, events, Dates, Sets) have no own keys: compared by identity, passed through",
            "class El {}",
            "const a = new El(), b = new El(), set = new Set([1]), usp = new URLSearchParams('q=1'), when = new Date(0);",
            "const jv = __pe.jv;",
            "const st2 = reactive({ m: { x: 1 } }, () => {}, () => {});",
            "out.identity = [",
            "  ['eq(a, b)', jv.eq(a, b), false], ['eq(a, a)', jv.eq(a, a), true], ['ne(a, b)', jv.ne(a, b), true],",
            "  ['eq(a, {})', jv.eq(a, {}), false], ['eq([a], [b])', jv.eq([a], [b]), false], ['eq([a], [a])', jv.eq([a], [a]), true],",
            "  ['eq(Date, Date)', jv.eq(when, new Date(0)), false], ['eq(set, new Set)', jv.eq(set, new Set([1])), false],",
            "  ['contains([a], b)', jv.contains([a], b), false], ['contains([a], a)', jv.contains([a], a), true],",
            "  ['without([a, b], a)', jv.without([a, b], a).length === 1 && jv.without([a, b], a)[0] === b, true],",
            "  ['copyMap(set) is set', jv.copyMap(set) === set && set.has(1), true],",
            "  ['sortedMap(usp) is usp', jv.sortedMap(usp) === usp && typeof usp.get === 'function', true],",
            "  ['get(usp, q)', jv.get(usp, 'q'), '1'],",
            "  ['keys(el)', jv.keys(a).length, 0], ['values(set)', jv.values(set).length, 0],",
            "  ['php.copy(el)', php.copy(a) === a, true], ['php.copy(set)', php.copy(set) === set, true],",
            "  ['php.unset(set)', php.unset(set, 'has') === set && typeof set.has === 'function', true],",
            "  ['php.copyMap(usp)', php.copyMap ? php.copyMap(usp) === usp : true, true],",
            "  ['state keeps an element', (st2.m.x = a, st2.m.x === a), true],",
            "  ['state element eq', jv.eq(st2.m.x, b), false],",
            "].map(([name, got, want]) => [name, String(got), String(want)]);",
            "console.log(JSON.stringify(out));");
        Path tmp = Files.createTempFile("lyn-parity-", ".cjs");
        String nodeOut;
        try {
            Java8.writeString(tmp, script);
            nodeOut = runNode(tmp);
        } finally {
            Files.deleteIfExists(tmp);
        }
        Map<String, Object> js = LynJson.parseObject(nodeOut.trim());
        @SuppressWarnings("unchecked") List<Object> jsExprDumps = (List<Object>) js.get("exprs");
        @SuppressWarnings("unchecked") List<Object> jsStates = (List<Object>) js.get("states");

        List<String> failures = new ArrayList<>();
        int known = KNOWN_DIFFERENCES.length;
        int plain = EXPRESSIONS.length;
        for (int i = 0; i < plain; i++) {
            check(failures, exprs.get(i), javaDumps.get(i), String.valueOf(jsExprDumps.get(i)));
        }
        for (int i = 0; i < known; i++) {
            String[] k = KNOWN_DIFFERENCES[i];
            check(failures, k[0] + " (on the server)", k[1], javaDumps.get(plain + i));
            check(failures, k[0] + " (in the browser, a known difference)", k[2], String.valueOf(jsExprDumps.get(plain + i)));
        }
        for (int i = 0; i < states.size(); i++) {
            StateCase c = states.get(i);
            @SuppressWarnings("unchecked") Map<String, Object> res = (Map<String, Object>) jsStates.get(i);
            if (res.containsKey("error")) {
                failures.add("state: " + c.name + "\n      JS threw: " + res.get("error"));
                continue;
            }
            // The server's side: the map as it sent it, then as a LinkedHashMap parsed from that JSON, changed
            String sentDump = dump(c.server);
            Map<String, Object> changed = new LinkedHashMap<>(LynJson.parseObject(LynJson.stringify(c.server)));
            for (Object[] op : c.ops) {
                if ("put".equals(op[0])) changed.put((String) op[1], op[2]);
                else changed.remove(op[1]);
            }
            String changedDump = dump(changed);
            check(failures, "state: " + c.name + " (as parsed)", jsonKeysDump(c.server), String.valueOf(res.get("parsed")));
            check(failures, "state: " + c.name + " (changed through state's proxy)", changedDump, String.valueOf(res.get("proxy")));
            check(failures, "state: " + c.name + " (changed with setKey/delKey)", changedDump, String.valueOf(res.get("plain")));
            check(failures, "state: " + c.name + " (php.copy)", changedDump, String.valueOf(res.get("copy")));
            check(failures, "state: " + c.name + " (keys(m))", dump(new ArrayList<>(changed.keySet())), String.valueOf(res.get("keys")));
            String back = LynJson.stringify(changed);
            check(failures, "state: " + c.name + " (JSON back to the server, from the proxy)", back, String.valueOf(res.get("proxyJson")));
            check(failures, "state: " + c.name + " (JSON back to the server)", back, String.valueOf(res.get("plainJson")));
            check(failures, "state: " + c.name + " (the server reads it back)", changedDump, dump(LynJson.parse(String.valueOf(res.get("proxyJson")))));
            if (sentDump.isEmpty()) failures.add("state: " + c.name + ": empty dump");
        }

        @SuppressWarnings("unchecked") List<Object> identity = (List<Object>) js.get("identity");
        for (Object row : identity) {
            List<?> r = (List<?>) row;
            check(failures, "identity: " + r.get(0), String.valueOf(r.get(2)), String.valueOf(r.get(1)));
        }

        int total = plain + 2 * known + 8 * states.size() + identity.size();
        if (report) {
            System.out.println("ParityTest: " + failures.size() + " of " + total + " checks differ" + (failures.isEmpty() ? "" : ":\n  - " + String.join("\n  - ", failures)));
            return assertions;
        }
        if (!failures.isEmpty()) {
            throw new AssertionError(failures.size() + " parity mismatch(es) between Java and the browser:\n  - " + String.join("\n  - ", failures));
        }
        return assertions;
    }

    private static void check(List<String> failures, String label, String java, String js) {
        assertions++;
        if (!java.equals(js)) failures.add(label + "\n      Java: " + java + "\n      JS:   " + js);
    }

    /**
     * Each value with its kind, each map with its keys' types in their order. An integral double is compared as the
     * int it equals: JSON writes Java's 2.0 as 2, and the browser has one kind of number (see KNOWN_DIFFERENCES).
     */
    static String dump(Object v) {
        if (v == null) return "null";
        if (v instanceof Boolean) return "bool:" + v;
        if (v instanceof Integer || v instanceof Long || v instanceof Short || v instanceof Byte) return "int:" + v;
        if (v instanceof Double || v instanceof Float) {
            double d = ((Number) v).doubleValue();
            if (!Double.isInfinite(d) && d == Math.rint(d) && Math.abs(d) < 9.223372036854775807E18 && !(d == 0 && 1 / d < 0)) return "int:" + (long) d;
            return "double:" + d;
        }
        if (v instanceof String || v instanceof Character) return "str:" + LynJson.quote(String.valueOf(v));
        if (v instanceof Collection<?>) {
            List<String> parts = new ArrayList<>();
            for (Object o : (Collection<?>) v) parts.add(dump(o));
            return "[" + String.join(",", parts) + "]";
        }
        if (v instanceof Map<?, ?>) {
            List<String> parts = new ArrayList<>();
            for (Map.Entry<?, ?> e : ((Map<?, ?>) v).entrySet()) parts.add(dump(e.getKey()) + "=" + dump(e.getValue()));
            return "{" + String.join(",", parts) + "}";
        }
        return "obj:" + v.getClass().getSimpleName();
    }

    /** dump() of a map as JSON carries it: its keys as strings, in their order. */
    private static String jsonKeysDump(Object v) {
        return dump(LynJson.parse(LynJson.stringify(v)));
    }

    /** Each expression's result on the server: compiled by javac as a LynBase subclass's static method. */
    private static List<String> javaResults(List<String> exprs) throws Exception {
        StringBuilder src = new StringBuilder("package dev.lyn.paritygen;\n\nimport dev.lyn.runtime.*;\nimport java.util.*;\n\n"
            + "public final class ParityFixtures extends LynBase {\n");
        for (int i = 0; i < exprs.size(); i++) {
            src.append("    public static Object t").append(i).append("() { return (Object) (").append(exprs.get(i)).append("); }\n");
        }
        src.append("}\n");
        Path dir = Files.createTempDirectory("lyn-parity-java-");
        try {
            Path pkg = Files.createDirectories(dir.resolve("dev/lyn/paritygen"));
            Path file = pkg.resolve("ParityFixtures.java");
            Java8.writeString(file, src.toString());
            JavaCompiler javac = ToolProvider.getSystemJavaCompiler();
            if (javac == null) throw new IllegalStateException("ParityTest needs a JDK (javac)");
            DiagnosticCollector<JavaFileObject> diags = new DiagnosticCollector<>();
            try (StandardJavaFileManager fm = javac.getStandardFileManager(diags, null, StandardCharsets.UTF_8)) {
                List<String> opts = Arrays.asList("-nowarn", "-d", dir.toString(), "-classpath", System.getProperty("java.class.path", ""));
                boolean ok = Boolean.TRUE.equals(javac.getTask(null, fm, diags, opts, null, fm.getJavaFileObjects(file.toFile())).call());
                if (!ok) throw new AssertionError("Parity fixtures don't compile: " + diags.getDiagnostics());
            }
            List<String> out = new ArrayList<>();
            try (URLClassLoader loader = new URLClassLoader(new URL[] { dir.toUri().toURL() }, ParityTest.class.getClassLoader())) {
                Class<?> cls = loader.loadClass("dev.lyn.paritygen.ParityFixtures");
                for (int i = 0; i < exprs.size(); i++) {
                    Method m = cls.getMethod("t" + i);
                    try {
                        out.add(dump(m.invoke(null)));
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        out.add("threw: " + e.getCause());
                    }
                }
            }
            return out;
        } finally {
            deleteTree(dir.toFile());
        }
    }

    private static void deleteTree(File f) {
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }

    private static String runNode(Path script) throws Exception {
        Process proc = new ProcessBuilder("node", script.toString()).redirectErrorStream(true).start();
        String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
        int code = proc.waitFor();
        if (code != 0) throw new AssertionError("node exited " + code + " running the parity script:\n" + output);
        return output;
    }
}
