# Browser Stdlib & Tree-Shaking (`__pe.jv`)

Lyn Java lets you write idiomatic Java collection, string, and math helpers inside reactive JSX and event handlers. During compilation:

1. On the JVM (SSR), methods on `LynBase` execute natively in Java.
2. In the browser, `JavaToJs` maps calls to `__pe.jv.*` helpers defined in `runtime/java.js` and compiled to `runtime/dist/java.json`.
3. `BrowserRuntime.emitJavaHelpers(usedJv)` **tree-shakes** the helper map per page — only the exact helpers referenced by interactive islands on that page are inlined!

## Available Helpers (SSR + Browser Parity)

### Collections & Maps
- `map(list, x -> ...)` — transform every element into a new list
- `filter(list, x -> ...)` — keep matching elements
- `find(list, x -> ...)` — first matching element or `null`
- `any(list, x -> ...)` — `true` if any element matches
- `count(list, x -> ...)` — count elements matching predicate
- `size(x)` / `len(x)` / `isEmpty(x)` — works on `List`, `Map`, and `String`
- `get(obj, key)` / `obj.get(key)` — safe map key or list index lookup
- `concat(list, item)` — a new list with `item` appended as one element, on both sides: `concat(listOf(1), listOf(2, 3))` is `[1, [2, 3]]`. To join two lists, copy one and `addAll` the other (`List<Object> all = new ArrayList<>(a); all.addAll(b);`)
- `sort(list)` / `sort(list, (a, b) -> ...)`, `reverse(list)`, `keys(map)`, `values(map)` — `sort(list)` uses natural order on both sides: numbers by value (`[1, 9, 10, 100]`), text as `String.compareTo` orders it, numbers before text, `null` first
- `sortBy(list, key, desc)` — sort maps by one key: numerically when both values are numbers (or numeric strings), else case-insensitively; stable
- `slice(list, from, to)` — elements `[from, to)`, bounds clamped like JavaScript's `Array.slice`
- `range(from, to)` — the integers `from..to`, both included
- `withKey(map, key, value)` — a copy of the map with one key set (state updates replace a map rather than change it)
- `without(list, item)` — a copy without the elements equal to `item`
- `fieldErrors(err)` — in a `catch` after a server function call, the field → message map of a failed `validate(...)` (empty for other errors)
- `listOf(...)` / `List.of(...)` / `Arrays.asList(...)` → JS `[...]`
- `new ArrayList<>()` / `new LinkedList<>()` → `[]`, `new ArrayList<>(list)` → a copy; `new HashSet<>(list)` → a copy without duplicates. A `HashSet` lists its elements in hash order on the server and in first-seen order in the browser: when the order shows, use `new LinkedHashSet<>(list)` (first-seen order on both sides) or `new TreeSet<>(list)` (natural order on both sides)
- `new HashMap<>()` / `new LinkedHashMap<>()` / `new TreeMap<>()` → `{}`, `new HashMap<>(map)` / `new LinkedHashMap<>(map)` → a copy in `map`'s key order, `new TreeMap<>(map)` → a copy with its keys sorted as `String.compareTo` sorts them
- `throw new IllegalStateException(msg)` (any `...Exception` or `...Error`) → a JavaScript `Error` that knows its Java type, so `err.getMessage()` works and each `catch` clause takes the types it names (see [Code in event handlers](#code-in-event-handlers))
- `new Date()`, `new URL(...)` and other constructors the browser has stay as they are; any other `new X(...)` is a compile error at its line (`lynj check` reports it), because the browser has no such class
- `mapOf(k1, v1, ...)` / `Map.of(k1, v1, ...)` → a JS object with the keys in the order written (see [Java in the browser](#java-in-the-browser))

### Strings & Comparisons
- `str(x)` / `String.valueOf(x)` — null-safe string conversion, as Java writes values: `[1, a]` for a list, `{k=v}` for a map, `1.0E-4` for a double
- `num(x)` — parse a number as `Double.parseDouble` does (`"1e3"`, `" 2 "`, `"1.5d"`, `"NaN"`), `0` for anything else (`"0x10"`, `""`, `true`)
- `truthy(x)` — consistent Java/JS truthiness
- `eq(a, b)` / `a.equals(b)` / `ne(a, b)` — `Objects.equals` (lists item by item, maps by their entries in any order), or the same `String.valueOf`. In the browser an object that isn't data (an element, an event, a `Date`, a `Set`) equals itself only, and the map helpers pass it through as it is
- `upper(s)`, `lower(s)`, `trim(s)`
- `contains(haystack, needle)`, `startsWith(s, p)`, `endsWith(s, p)`
- `join(sep, list)`, `split(s, sep)`. The helper `split` takes the text first and the separator second, splits at the separator as written (`split("a.b", ".")` is `[a, b]`; not a regular expression) and keeps empty parts (`split("a,,b,", ",")` is `[a, , b, ]`). The method `s.split(regex)` is Java's on both sides: a regular expression, trailing empty parts dropped

### Math & Z-Index
- `min(a, b, ...)` / `min(list)`, `max(...)`, `sum(list)` / `sum(list, x -> ...)` — numbers (`Double`/`double` in Java)
- `toInt(x)` — a number truncated to an `int`, `0` for anything that isn't one (form values arrive as strings)
- `ceilDiv(a, b)` — `a / b` rounded up, for page counts
- `Math.max`, `Math.min`, `Math.abs` and the other `Math.*` calls pass through to JavaScript's `Math`; `Math.round` rounds halves up as Java does (`Math.round(-2.5)` is `-2`), and `Math.floorDiv`, `Math.floorMod`, `Math.toRadians` and `Math.toDegrees` are Java's. Casts work as in Java: `(int) 3.7` is `3`, `(char) 66` is `"B"` (see [Code in event handlers](#code-in-event-handlers))
- `zIndex(layer)`, `zIndexNext(layer)`, `zIndexRelease(layer, val)`

Derived values (a component local computed from state) are computed once per browser update, however many bindings read them, and again after the next state change.

## Code in event handlers

Event handlers (`onClick={() -> { ... }}`) and block lambdas are Java statements, translated one by one into
JavaScript. `lynj check`, `lynj compile` and `lynj serve` report what can't be translated as a compile error at its
line, so a page never gets JavaScript that doesn't run. This works:

```java
<button onClick={() -> {
    String acc = "";
    for (int i = 0; i < size(ids); i++) {               // classic for, typed locals
        acc = acc + get(ids, i);
    }
    for (Object x : rows) acc = acc + x;                // for-each
    String r;                                           // declared now, assigned later
    switch (count) {
        case 0: r = "zero"; break;
        case 1: case 2: r = "few"; break;               // or arrow cases: case 1, 2 -> r = "few";
        default: r = "many";
    }
    List<Map<String, Object>> picked = new ArrayList<>();
    final int limit = (int) Math.ceil(size(rows) / 2.0); // casts truncate as in Java
    int a, b = 2;                                       // several in one declaration
    try {
        total = Integer.parseInt(input);
    } catch (NumberFormatException e) {                 // several clauses, | and finally work
        error = "not a number: " + e.getMessage();
    }
    out = acc + ":" + r;
}}>Go</button>
```

- **Statements:** declarations of any type (generics, arrays such as `int[] xs = new int[3]` or `= {1, 2}`, `final`,
  `var`, several names at once), `if`/`else`, `for`, for-each, `while`, `do`/`while`, `switch` (`case A:`, `case A, B:`,
  `case A ->`), labels with `break`/`continue`, `return`, `throw`, and `try`/`catch`/`finally`.
- **Exceptions:** `new XxxException(msg)` knows its Java type, so a `catch (NumberFormatException e)` clause takes it
  and a `catch (IllegalStateException e)` clause before it doesn't. The usual hierarchy holds (`NumberFormatException`
  is an `IllegalArgumentException` is a `RuntimeException` is an `Exception`). An error the browser raises itself (a
  `TypeError`, a failed server call) has no Java type: any `catch` clause takes it.
- **Casts:** `(int)`, `(long)`, `(short)`, `(byte)` truncate toward zero like Java, `(double)`/`(float)` give a number,
  `(char) 66` gives `"B"` and `(int) 'A'` gives `65`. Reference casts (`(String) o`, `(List<Object>) get(rec, "tags")`)
  are there for javac and do nothing in the browser. `x instanceof String` (and `Integer`, `Double`, `Number`,
  `Boolean`, `List`, `Map`, `Set`, `Collection`) works.
- **Java records** are plain objects in the browser: read a component with `get(task, "title")`, not `task.title()`.
- **Lists inside records:** javac needs the cast and the browser accepts it, so a list held in a map is used as
  `map((List<Object>) get(item, "tags"), t -> (<em>{t}</em>))`.
- **Java methods** on strings: `length`, `isEmpty`, `charAt`, `substring`, `indexOf`, `lastIndexOf`, `contains`,
  `startsWith`, `endsWith`, `equals`, `equalsIgnoreCase`, `compareTo`, `compareToIgnoreCase`, `toUpperCase`,
  `toLowerCase`, `trim`, `strip`, `isBlank`, `replace`, `replaceAll`, `replaceFirst`, `matches`, `split`, `concat`,
  `repeat`, `toCharArray`. On lists: `size`, `isEmpty`, `get`, `set`, `add`, `addAll`, `remove`, `removeIf`, `contains`,
  `indexOf`, `lastIndexOf`, `subList`, `clear`, `sort`, `forEach`. On maps: `get`, `getOrDefault`, `put`, `putAll`,
  `putIfAbsent`, `remove`, `containsKey`, `containsValue`, `keySet`, `values`, `entrySet`, `size`, `isEmpty`, `clear`.
  For state, prefer replacing the value (`rows = concat(rows, x)`, `m = withKey(m, k, v)`) to changing it in place.
- **Java classes:** `Integer.parseInt`/`Long.parseLong` (with `NumberFormatException`), `Integer.valueOf`,
  `Integer.toString`, `Integer.MAX_VALUE`/`MIN_VALUE` (and `Long`'s, `Double`'s), `Double.parseDouble`,
  `Double.isNaN`, `Boolean.parseBoolean`, `String.valueOf`, `String.join`, `Objects.equals`/`isNull`/`nonNull`/
  `toString`/`requireNonNull`, `Character.isDigit`/`isLetter`/`isLetterOrDigit`/`isWhitespace`/`isUpperCase`/
  `isLowerCase`, `Collections.emptyList`/`emptyMap`/`unmodifiableList`, `Arrays.asList`/`toString`/`sort`,
  `List.of`/`Set.of`/`Map.of`/`copyOf`, `System.currentTimeMillis`, `System.nanoTime` and `System.out.println`
  (to the console).
- **Server functions** of any `.lynj` file in the project are called over RPC from a handler, as described in
  [Components & State](components.md#zero-asyncawait-server-calls).
- **Names:** locals and lambda parameters may have any Java name. Names the generated code uses (`s`, `p`, `e`, `el`)
  or that JavaScript reserves (`function`, `in`, `delete`, `typeof`, `arguments`, `let`, ...) are renamed for you.
- **Characters** are one-character strings in the browser: `"Hello".charAt(1)` is `"e"`, and `c == 'e'` works.

These don't translate and are compile errors at their line: `synchronized`, `assert`, try-with-resources, local and
anonymous classes, method references (`String::valueOf`; write the lambda), streams (`list.stream()`; use `map`,
`filter`, ...), `this`/`super`, switch expressions, text blocks and `instanceof` with a variable, `String.format` (concatenate, or format on the
server), `new StringBuilder()` and other classes the browser doesn't have, server-only helpers (`rawHtml`, `validate`,
`env`, `dispatchJob`, ...), and names the browser has no value for (a field of the file other than a `static final`
constant, a method of a helper class in `src/`). Calling a server function from markup an island re-renders (not a
handler) is also an error, since the browser would call the server on every update: call it in an event handler and
keep the result in state, or compute the value on the server before `return`.

## Java in the browser

The same code runs on the JVM for the first render and in the browser afterwards. `ParityTest` runs a set of fixtures
both ways (`bin/test`) and compares the results with each map key's type and place and each number's kind kept.

**Map key order.** `mapOf(...)`, `withKey(...)`, `fieldErrors(...)` and every map the server parses from JSON are
`LinkedHashMap`s: their keys stay in the order they were added. The browser keeps that order too, integer-like keys
included: `mapOf("b", 1, "10", 2, "2", 3)` loops as `b, 10, 2` in both (a plain JavaScript object would list `2, 10, b`).
State, server function results, live updates and context keep the key order the server wrote, and what the browser
sends back keeps the order it has. In the browser a new key goes last, a key set again keeps its place, and a key
removed and added again goes last, as `LinkedHashMap.put` and `remove` do.

The server decides the order of maps it builds itself: a `HashMap` lists its keys in hash order, a `TreeMap` sorted,
`Map.of(...)` in an order that changes from one JVM run to the next. The browser keeps whatever order the server sent,
but the maps browser code builds keep insertion order: `new HashMap<>(m)` copies `m` in its order where the server's
copy is in hash order, and `Map.of(...)` keeps the order written. Use `mapOf(...)` or `LinkedHashMap` for maps whose
order matters.

**Map keys are strings.** `mapOf` keys are `String.valueOf` of what you pass (`mapOf(1, "a")` has the key `"1"`, as in the
browser), and JSON has string keys only. A `Map<Integer, ...>` built on the server becomes string keys in the browser;
`get(m, 1)` finds the key `"1"` on both sides.

**Numbers.** The browser has one kind of number, so these differ from Java:

- A whole-number `double` is an int in the browser: JSON writes Java's `2.0` as `2`, so `str(2.0)` and `"n=" + 1.0` are
  `"2"` and `"n=1"` in the browser, `"2.0"` and `"n=1.0"` on the server, and `eq(1, 1.0)` is true in the browser only.
  Doubles with a fraction (`0.1 + 0.2`, `1.5E-4`, `1.23456785E7`), `NaN`, `Infinity` and `-0.0` print as Java prints them.
- Java's int arithmetic: `7 / 2` of two ints is `3` on the server and `3.5` in the browser, and an `int` past
  `2147483647` wraps around on the server only. Use `toInt(a / b)` (or `ceilDiv`) where an int result matters.
- A `long` past 2^53 (9007199254740992) loses its last digits in the browser: send ids that large as strings.
- `+` with a string is JavaScript's: `"x" + list` is `"x1,2"` in the browser; `str(list)` writes `[1, 2]` on both sides.
- `NaN`, `Infinity` and `-Infinity` have no JSON form: in state, server function results, live updates and context the
  server sends them as `null`, so a `NaN` the server computed is `null` (and `str(x)` is `"null"`) in the browser. A
  `NaN` the browser computes itself prints as `NaN`. Send such values as text (`str(x)`) when the browser must show them.
- Integers between -(2^53 - 1) and 2^53 - 1 (9007199254740991) are exact in the browser. JSON the server reads keeps
  larger integers exact (a `long`, or a `BigInteger` past `long`'s range, which only a `BigInteger`, `BigDecimal`,
  `Number`, `Object` or `String` parameter accepts), and writes them exactly; the browser rounds them to the nearest
  double.



Inspect the exact helpers and runtime modules emitted for any `.lynj` file via **Lyn Studio** (`/_lyn/studio` → Diagnostics) or the CLI:

```bash
./bin/lynj compile examples/taskboard/ui/pages/index.lynj --js
```

In production, runtime modules (`blocks.js`, `components.js`, `context.js`, `server.js`, `live.js`, `call.js`, `nav.js`) are included **only when used** (`hmr.js` is never loaded), keeping static MPA pages at **0 bytes JS**. In development mode (`dev: true`), all runtime modules plus `hmr.js` are loaded so adding `state()`, `live()`, `call()`, or `context()` during Hot Module Replacement works without a full page reload.
