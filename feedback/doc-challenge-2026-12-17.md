# Lyn Java: docs-only challenge (2026-12-17)

## 1. Summary

I built one app (`feedback/doc-challenge-2026-12-17/app/`) using only the documentation. It has:

- a heavy server-rendered page (components nested 10 deep, a recursive `TreeNode` drawing a 50-level, 2,000-node tree, long if/else-if chains, short-circuit markup, three nested loops with `continue`/`break outer`, special numbers);
- a 10,000-row table filtered, sorted and paged on the server (catch-all route), plus a JSON endpoint and an RPC for the same query;
- parsers (RFC 4180 CSV, a recursive-descent expression parser, a markdown subset) exposed over RPC, `@Route` JSON and multipart upload;
- a browser-heavy records editor (validation, nested state, add/edit/remove/reorder, keyed list, client-side CSV import, derived totals) compared exactly with the same totals computed by an RPC;
- a 101-expression parity page that evaluates the same Java expressions at SSR, over RPC and in the browser;
- a 3-step wizard with server state in the signed session cookie, login, `@Auth` pages and RPCs, live counter across two browsers, `call()` uploads, hostile-input pages, and `--prod` checks.

I drove the browser with headless Chrome 159 over the DevTools protocol, and the server with curl and Python.

The server side is solid. Escaping, URL-scheme blocking, CSRF, auth, the size limits, 10k-row renders and parsing all held up. Most of the serious problems are in the Java-to-browser translation. Several ordinary Java constructs pass `lynj check` but are emitted verbatim into the page's JavaScript. That is a SyntaxError that switches off **every** handler on the page. Records that contain lists can't be used in browser code at all, because the cast Java needs is one of those constructs.

| Category | High | Medium | Low | Total |
|---|---|---|---|---|
| Bug | 0 | 7 | 2 | 9 |
| Crash | 2 | 3 | 0 | 5 |
| Parity | 1 | 0 | 2 | 3 |
| Security | 0 | 0 | 1 | 1 |
| Perf | 0 | 0 | 0 | 0 |
| Doc gap | 1 | 4 | 6 | 11 |
| Doc wrong | 0 | 1 | 1 | 2 |
| **Total** | **4** | **15** | **12** | **31** |

**Top 5**

1. **DC-01 (Crash, High):** `for (int i...)`, `for (T x : list)`, typed locals inside a nested block, `String r;`, `List<Map<...>> x = ...`, `final` and every cast are copied verbatim into the browser JavaScript. `lynj check` says OK, the page gets a SyntaxError, and no handler on it works.
2. **DC-02 (Doc gap, High):** Lists nested in records can't be used in browser code. Java needs `(List<Object>) get(rec, "tags")` to compile, and the browser can't run the cast.
3. **DC-03 (Parity, High):** `concat(list, item)` flattens `item` in the browser when it is a list (`[[1], 2, 3]`), but appends it on the server (`[[1], [2, 3]]`).
4. **DC-04 (Crash, High):** A plain local (not `state`) used inside an island is undefined in the browser. The first update throws `ReferenceError: ids is not defined`, and `lynj check` says nothing.
5. **DC-13 (Bug, Medium):** `<textarea value={x}>`, as in `docs/snippets.md:56`, renders an attribute, so the textarea shows empty even though the state holds text. Submitting then sends text the user never saw.

---

## 2. Findings

Unless noted, the server was `lynj serve <app> --port 9210` (dev), or the programmatic boot in `app/boot/Main.java` on port 9212, which adds the session middleware. Browser results come from headless Chrome. The driver scripts are in `app/tools/browser/`.

### DC-01: Common Java statements in handlers become a page-wide SyntaxError; `lynj check` passes them
- **Category / severity:** Crash, High
- **Docs:** `docs/cli.md:11`: `lynj check` validates "Java in event handlers the browser cannot run". `llms.txt:86`: "Never use Java primitive casts (`(int) x`) ... (`lynj check` catches browser-incompatible Java)". `docs/browser-stdlib.md:47`: "Casts such as `(int) x` don't translate" (casts are documented as unsupported, but the docs say check catches them).
- **Repro** (`app/repros/handler-constructs.lynj.txt`; each button tested alone on its own page):
  ```java
  <button id="b1" onClick={() -> { String acc = ""; for (Object x : xs) { acc = acc + x + ";"; } out = "foreach:" + acc; }}>1</button>
  <button id="b9" onClick={() -> { String r; switch (toInt(get(xs, 0))) { case 3: r = "three"; break; default: r = "other"; } out = "switch:" + r; }}>9</button>
  <button id="b16" onClick={() -> { out = "cast:" + ((int) 3.7); }}>16</button>
  // and in the parity / client pages:
  for (int i = 0; i < size(browser); i++) { ... }
  while (i < n) { String ch = csvText.substring(i, i + 1); ... }
  List<Map<String, Object>> next = items;      // top level of the handler
  final int k = idx;
  ```
- **Expected:** a `lynj check` error, or working JavaScript.
- **Actual:** `lynj check` prints `OK: 1 .lynj files compiled cleanly`. The browser console on page load shows:
  ```
  b1  exception: SyntaxError: Unexpected identifier 'x'
  b9  exception: SyntaxError: Unexpected identifier 'r'
  b10 exception: SyntaxError: Unexpected identifier 'ch'
  b16 exception: SyntaxError: Unexpected number
  parity page: SyntaxError: Unexpected identifier 'i'
  client page: SyntaxError: Unexpected identifier 'ch' / Invalid left-hand side in assignment
  ```
  The page's JavaScript shows the Java copied as it is:
  ```
  let bad = 0; for(int i = 0; i < __pe.jv.size(s.browser); i++) { ...
  while(i < n) {\n String ch = s.csvText.substring(i, i + 1); ...
  let skipped = 0; List<Map<String, Object>> next = s.items; let nid = s.nextId;
  ...; final int k = idx; ...
  __pe.jv.join(",", (List<Object>) __pe.jv.get(it, "tags"))
  ```
  One such statement anywhere on a page stops every handler on that page, not only the one that contains it. In the 19-button probe page, no button responded.
  A typed declaration *at the top level* of a handler is translated (`int bad = 0` → `let bad = 0`). `while`, `do/while`, `continue` and `break` work.
- **Reproduced:** 9 constructs, each on its own page, plus 4 times in the main app.

### DC-02: Records that contain lists can't be used in browser code
- **Category / severity:** Doc gap, High
- **Docs:** `docs/browser-stdlib.md:12-18` (`map`, `filter`, `get(obj, key)`). Nothing explains how to iterate a list held inside a map. The brief's "lists of records with nested lists" is a standard case.
- **Repro:**
  ```java
  List<Map<String, Object>> items = state(listOf(mapOf("id", 1, "tags", listOf("a", "b"))));
  ... {map(get(it, "tags"), t -> (<em>{t}</em>))} ...
  ```
- **Actual:** Without a cast, javac rejects it:
  ```
  client.lynj:52:1: method map in class dev.lyn.runtime.LynBase cannot be applied to given types;
    required: java.util.Collection<T>,java.util.function.Function<T,R>
    found:    java.lang.Object,(t)->(rawH[...]m>"))
  ```
  With `(List<Object>) get(it, "tags")` it compiles, but the cast is emitted verbatim. The browser receives `__pe.jv.map((List<Object>) __pe.jv.get(it, "tags"), ...)`, which gives `SyntaxError: Invalid left-hand side in assignment`. The same happens with `(List)` and `(String)`:
  ```
  "raw:" + __pe.jv.size((List) __pe.jv.get(s.rec, "tags"));   -> SyntaxError: missing ) after argument list
  ```
  My workaround was to store tags as a comma-joined string and use `split()`.
- **Reproduced:** 3 times (client page, live page log list, cast probe).

### DC-03: `concat()` flattens list items in the browser only
- **Category / severity:** Parity, High
- **Docs:** `docs/browser-stdlib.md:19`: "`concat(list, item)` — return new list with `item` appended"
- **Repro** (`app/repros/concat-split-sort.lynj.txt`):
  ```java
  int t = state(0);
  String a = str(concat(listOf(listOf(1)), listOf(2, 3))) + t;
  String b = str(size(concat(listOf(), listOf("x", "y")))) + t;
  ```
  Then click a button that sets `t = 1`.
- **Actual:**
  ```
  a: ssr="[[1], [2, 3]]0" browser="[[1], 2, 3]1"
  b: ssr="10"             browser="21"
  ```
  My client-side CSV import built rows with `rows = concat(rows, row)`. In the browser it produced one flat list of 17 cells instead of 5 rows: `parsed 17 rows, added 0, skipped 17`.
- **Reproduced:** 2 times.

### DC-04: Plain locals used inside an island are undefined in the browser
- **Category / severity:** Crash, High
- **Docs:** `docs/components.md:48`: "Any local variable referencing a reactive state ... automatically becomes a reactive derived expression". Nothing covers locals that don't reference state, and `lynj check` doesn't flag them.
- **Repro:**
  ```java
  public LynNode Parity() {
      List<String> ids = parityIds();            // plain local from a server call
      List<Object> browser = state(listOf());
      return (<table>{map(range(0, size(ids) - 1), i -> (<tr id={"row-" + get(ids, i)}> ... ))}</table>);
  }
  ```
- **Actual:** SSR is correct. The first state change in the browser logs:
  ```
  error: [Lyn] <Parity> rendering block 1 failed: ReferenceError: ids is not defined
      at 1 (http://127.0.0.1:9210/parity:34:1113)
  ```
  The block then stops updating. Changing it to `List<String> ids = state(parityIds());` fixed it.
- **Reproduced:** 2 times.

### DC-05: Reactive rows placed directly in `<table>` break updates
- **Category / severity:** Crash, Medium
- **Docs:** not documented. No example shows `{map(...)}` directly inside `<table>`.
- **Repro** (`app/repros/parity-rows-directly-in-table.lynj.txt`): `<table id="parity">{map(range(...), i -> (<tr>...</tr>))}</table>` inside an island.
- **Actual:**
  ```
  exception: NotFoundError: Failed to execute 'replaceChild' on 'Node': The node to be replaced is not a child of this node.
      at W (http://127.0.0.1:9210/_lyn/assets/blocks.js?v=3c268992d4:1:7161)
  ```
  The likely cause is the HTML parser moving the `<tr>`s into an implied `<tbody>`, away from Lyn's markers. Wrapping the rows in an explicit `<tbody>` fixes it. After that the parity page ran: `status after: done mismatches=19`.
- **Reproduced:** 2 times.

### DC-06: Children between a component's tags don't compile
- **Category / severity:** Bug, Medium
- **Docs:** `docs/pages.md:19-23` and `llms.txt:55` document `props.get("children")` for layouts only. Nothing covers children for ordinary components.
- **Repro** (`app/repros/children.lynj.txt`):
  ```java
  public LynNode Wrap(LynNode children) { return (<div class="wrap">{children}</div>); }
  public LynNode Index() { return (<section><Wrap><p>child</p></Wrap></section>); }
  ```
- **Actual:**
  ```
  index.lynj:2:1: incompatible types: dev.lyn.runtime.LynNode cannot be converted to java.lang.String
  ```
  The same error appears with `Wrap(String children)`, `Wrap(List<LynNode> children)`, `Wrap(Map<String,Object> props)` and `<Wrap>plain text</Wrap>`. With two child elements the error becomes `bad operand types for binary operator '+'  first type: dev.lyn.runtime.LynNode second type: dev.lyn.runtime.LynNode`. Passing `children={(<p>child</p>)}` as a prop works.
- **Reproduced:** 6 variants.

### DC-07: A `state(...)` that spans lines (or contains a raw U+2028) isn't recognised
- **Category / severity:** Bug, Medium
- **Docs:** `docs/studio-lsp-testing.md:69-70`: "statements ... copied as written, multi-line ones included"; "Generated statements (`state(...)`, ...) map to the line they were declared on".
- **Repro** (`app/repros/multiline-state.lynj.txt`):
  ```java
  int n = state(
      5);
  ```
- **Actual:**
  ```
  index.lynj:2:1: cannot find symbol
    symbol:   method state(int)
  ```
  The same happens with a long `List<Map<String, Object>> items = state(listOf(\n mapOf(...),\n ...));` and with `String v = state("a<U+2028>b");` on a single line.
- **Reproduced:** 4 times.

### DC-08: `split()` takes its arguments in the opposite order from the docs
- **Category / severity:** Doc wrong, Medium
- **Docs:** `docs/browser-stdlib.md:41`: "`join(sep, list)`, `split(sep, s)`"
- **Repro:** `str(split(",", "a,b,c"))` and `str(split("a,b,c", ","))`, at SSR and after a browser update.
- **Actual** (the same on both sides):
  ```
  a: ssr="[,]0"        browser="[,]1"          <- split(",", "a,b,c") as documented
  b: ssr="[a, b, c]0"  browser="[a, b, c]1"    <- split(s, sep)
  c: split("a,,b,,", ",") -> "[a, , b, , ]"    (trailing empties kept, unlike String.split)
  d: split("a.b.c", ".")  -> "[a, b, c]"       (literal separator, not a regex)
  f: split("", ",")       -> "[]"
  ```
- **Reproduced:** 2 times.

### DC-09: `sort(list)` sorts numbers as text
- **Category / severity:** Doc gap, Medium
- **Docs:** `docs/browser-stdlib.md:20`: "`sort(list)` / `sort(list, (a, b) -> ...)`". It gives no ordering rule. `sortBy` (line 21) explicitly sorts numbers numerically.
- **Repro:** `str(sort(listOf(10, 9, 1, 100)))`, `str(sort(listOf(10.5, 9, -1, 2)))`
- **Actual** (server and browser agree):
  ```
  h: ssr="[1, 10, 100, 9]0"   browser="[1, 10, 100, 9]1"
  i: ssr="[-1, 10.5, 2, 9]0"  browser="[-1, 10.5, 2, 9]1"
  ```
  A Java developer expects natural order (`[1, 9, 10, 100]`).
- **Reproduced:** 3 times (parity page, two probes).

### DC-10: Pages can't read the query string
- **Category / severity:** Doc gap, Medium
- **Docs:** `docs/pages.md:11-13`: params come from the path only. `docs/pages.md:78-84` and `docs/snippets.md:65-83` put filters in the query (`navigate("/?priority=high", mapOf("shallow", true))`), but nothing says how the server reads them back on reload. `Page.path()` returns the path only.
- **Repro** (`app/repros/query-params.lynj.txt`):
  ```java
  @Route("/probe/routed/:id")
  public LynNode RoutedProbe(String id, String q, int page) { ... }
  ```
  and `public LynNode QueryProbe(String q, int page, LynRequest req)` as a file page.
- **Actual:**
  ```
  GET /probe/routed/7?q=hi&page=3 -> <p id="id">id=[7]</p><p id="q">q=[]</p><p id="page">page=[0]</p>
  GET /probe/query?q=hi&page=3   -> q=[] page=[0] req=null
  GET /probe/path?q=hi&page=3    -> path=[/probe/path]
  ```
  My workaround for the 10k table was to encode the filter in a catch-all path (`/table/q/<text>/sort/<key>/<dir>/page/<n>`).
- **Reproduced:** 3 variants.

### DC-11: `lynj serve` gives no way to add middleware, sessions or the live allowlist
- **Category / severity:** Doc gap, Medium
- **Docs:** README "Quick Start" and `docs/cli.md` run apps with `lynj serve`. `docs/auth-and-middleware.md:28-33` (`app.use(LynApp.sessionMiddleware(...))`), `docs/live.md:52` (`app.project().liveHub().allow(...)`) and `setAuthChecker` all need a `LynApp` object. Only `docs/getting-started.md:105-120` shows how to get one, in a `main()` that `lynj serve` never runs. The fourth `DevServer` constructor argument (`false`) is not explained.
- **Repro:** With `lynj serve`, `ComponentContext.current().user()` is always null, and a page or RPC has no documented way to read a cookie. Pages get no `LynRequest` (see DC-10), and over RPC `LynRequest` is null (see DC-18).
- **Actual:** I had to write `app/boot/Main.java`, compile it against `target/lyn-java-0.1.0.jar` and run it with `java`. That loses `lynj serve` conveniences such as `--prod`. With it, the wizard, login and `@Auth` all worked (see "What held up").
- **Reproduced:** n/a (structural).

### DC-12: `@Route` endpoints silently accept malformed or too-deep JSON
- **Category / severity:** Bug, Medium
- **Docs:** `docs/endpoints.md:38-47`: body fields bind to parameters, "Conversion is strict, for endpoints and RPC alike". RPC answers `400 Invalid JSON body` for the same bodies.
- **Repro:**
  ```bash
  curl -H 'Content-Type: application/json' -H 'Accept: application/json' --data-binary '{"doc": [1,' /api/json
  curl ... --data-binary 'garbage' /api/csv
  # /api/json: Map<String,Object> body = req.jsonMap();  /api/csv: csvEndpoint(String text)
  ```
- **Actual:**
  ```
  {"doc": [1,   -> {"depth":0,"type":"null","keys":[],"echo":null} [200]     (jsonMap() is empty)
  not json      -> {"depth":0,"type":"null","keys":[],"echo":null} [200]
  [1,2,3]       -> {"depth":0,"type":"null","keys":[],"echo":null} [200]
  depth 500 {"doc":{...}} -> {"depth":0,"type":"null","keys":[],...} [200]   (RPC: 400 Invalid JSON body)
  garbage -> /api/csv: {"ok":false,"error":"Cannot invoke \"String.length()\" because \"s\" is null ...","ref":"49fb4fec3202"} [500]
  ```
- **Reproduced:** 8 bodies.

### DC-13: `<textarea value={x}>` shows empty while the state holds text
- **Category / severity:** Bug, Medium
- **Docs:** `docs/snippets.md:56`: `<textarea value={body} onInput={e -> { body = e.target.value; }}></textarea>`
- **Repro:** Snippet #2 copied as written, with `String body = state("Initial body text");`.
- **Actual:**
  ```
  SSR HTML: <textarea data-pe-e="3" id="b" value="Initial body text"></textarea>
  textarea value after hydration: ""
  submit -> err: "title is required"      (body was sent as "Initial body text", which the user never saw)
  ```
  The same happens on a static page (`/hostile/plain-text-value`: `static textarea value: "" input: "plain-text-value"`) and on the hostile island before its first change. After a state change the browser does set `.value`.
- **Reproduced:** 3 times.

### DC-14: NaN or Infinity as a component prop turns the whole page into a 400 JSON response
- **Category / severity:** Crash, Medium
- **Docs:** `docs/endpoints.md:42` ("decimals must be finite") is about endpoint and RPC binding. Nothing says it also applies to props passed between components during SSR.
- **Repro** (`app/repros/nan-prop.lynj.txt`): `public LynNode Show(Object v)`, used as `<Show v={Double.NaN} />`, or from `map(list, v -> (<Show v={v} />))` where the list contains NaN.
- **Actual:**
  ```
  GET /d -> {"ok":false,"error":"Invalid value for 'v': expected a Object"} [400]
  GET /c (ShowD(double v) with NaN) -> {"ok":false,"error":"Invalid value for 'v': expected a finite number"} [400]
  GET /render (Grade(Object score) with Double.NaN in the list) -> {"ok":false,"error":"Invalid value for 'score': expected a Object"} [400]
  ```
  A browser GET gets a JSON 400 instead of the page. The message ("expected a Object") doesn't say what was wrong. `{Double.NaN}` written straight into markup renders `NaN` correctly.
- **Reproduced:** 4 times.

### DC-15: A server function from another `.lynj` file, called in a handler, is a ReferenceError
- **Category / severity:** Bug, Medium
- **Docs:** `docs/components.md:78`: "Calling any server function defined in the file from an event handler compiles automatically ...". `docs/cli.md:11` says check flags handler code the browser can't run.
- **Repro:** `ui/pages/bigclient.lynj` handler: `rows = get(rowsRpc("", "id", false, 1, 10000), "rows");`, where `rowsRpc` is a public function in `ui/api/data.lynj`.
- **Actual:** `lynj check` passes. Clicking gives:
  ```
  error: [Lyn] <BigClient> click handler failed: ReferenceError: rowsRpc is not defined
  ```
  The emitted JavaScript is `rowsRpc("", "id", false, 1, 10000)` rather than `__lyn.callServer`. Moving the function into the same file fixed it.
- **Reproduced:** 1 time (deterministic).

### DC-16: A handler local named `s` collides with generated code
- **Category / severity:** Crash, Medium
- **Docs:** not documented. No names are reserved.
- **Repro:** `Map<String, Object> s = serverSum;` inside an `onClick` lambda.
- **Actual:** Every script check on the page fails with `ERR Identifier 's' has already been declared`, and none of the page's handlers work. The page's JavaScript shows handlers emitted as `fn: (s, p, e) => { ... }`. Renaming the local to `sv` fixed it. I didn't test `p` or `e` as local names.
- **Reproduced:** 1 time (deterministic).

### DC-17: Java library calls pass `lynj check` and fail at click time
- **Category / severity:** Bug, Medium
- **Docs:** `docs/cli.md:11`, `docs/browser-stdlib.md:31` ("any other `new X(...)` is a compile error at its line (`lynj check` reports it)"), `docs/ui-components.md:724`.
- **Repro:** one button each (`app/repros/handler-constructs.lynj.txt`). `new StringBuilder()` is correctly reported by check:
  ```
  index.lynj:11:59: `new StringBuilder(...)` cannot run in the browser ...
  ```
  None of these are reported:
  ```
  Integer.parseInt("42")        -> ReferenceError: Integer is not defined
  String.format("%.2f", 3.14)   -> TypeError: String.format is not a function
  Character.isDigit('5')        -> ReferenceError: Character is not defined
  Integer.toString(7)           -> ReferenceError: Integer is not defined
  Integer.MAX_VALUE / Long.MAX_VALUE -> emitted literally (ReferenceError)
  src.length()                  -> TypeError: s.src.length is not a function
  src.contains("b")             -> TypeError: s.src.contains is not a function
  xs.contains(2)                -> TypeError: s.xs.contains is not a function
  new ArrayList<>(xs).add(9)    -> TypeError: ys.add is not a function
  new LinkedHashMap<>().put(..) -> TypeError: m.put is not a function
  "  y ".trim()                 -> TypeError: Cannot read properties of undefined (reading 'jv')
                                   (emitted as  "  y ".__pe.jv.trim())
  ```
  These work: `src.equals(..)`, `src.isEmpty()`, `src.substring`, `src.indexOf`, `src.charAt`, `src.replace`, `src.toUpperCase()`, `src.split(",")`, `xs.size()`, `xs.get(1)`, `try/throw new IllegalStateException/catch`, ternaries.
- **Reproduced:** each once, in isolation.

### DC-18: Over RPC, an endpoint's `LynRequest` parameter is null
- **Category / severity:** Bug, Medium
- **Docs:** `docs/endpoints.md:3`: "Any lowercase method ... is callable as a server RPC. Adding `@Route(...)` exposes it directly". `docs/endpoints.md:36`: "`LynRequest req` ... receives the full request object."
- **Repro:** `@Route(value = "/api/json", methods = {"POST"}) public Map<String,Object> jsonEndpoint(LynRequest req) { req.jsonMap() ... }`, called as `{"fn":"jsonEndpoint","args":[]}`.
- **Actual:**
  ```
  {"ok":false,"error":"Cannot invoke \"dev.lyn.http.LynRequest.jsonMap()\" because \"req\" is null\n    at ui/api/parse.lynj:43 in jsonEndpoint()","ref":"1c3e92603441"} [500]
  ```
  `lynj list` shows all 5 `@Route` endpoints as RPCs too. A `methods = {"GET"}` endpoint is therefore also reachable by POST over `/_lyn/rpc`, where any code that relies on `req` fails.
- **Reproduced:** 1 time (deterministic).

### DC-19: Helper classes in `src/` need a package and an `import`, neither documented
- **Category / severity:** Doc gap, Medium
- **Docs:** `docs/getting-started.md:46-47` (`src/  # Optional helper .java classes compiled with .lynj` / `AppStore.java`). The examples call `TaskStore.rename(...)` and `TaskBoardStore.stats()` with no import, and nothing mentions `import` in `.lynj` files.
- **Repro** (`app/repros/default-package-helper.lynj.txt`): `src/AppStore.java` without a package; `{AppStore.hello()}` in a page.
- **Actual:**
  ```
  index.lynj:2:1: cannot find symbol
    symbol:   variable AppStore
    location: class dev.lyn.compiled.F_1_1_f0ac5b93
  # `import AppStore;` ->  index.lynj:1:1: '.' expected (in generated code, F_1_1_f0ac5b93.java:19)
  ```
  It works with `package app;` in the class and `import app.*;` as the first line of the `.lynj` file.
- **Reproduced:** 2 times.

### DC-20: The browser polls for `live()` updates; it doesn't use SSE
- **Category / severity:** Doc wrong, Low
- **Docs:** `docs/live.md:3`: "backed by Server-Sent Events (SSE) with automatic ETag `304 Not Modified` polling fallback". `docs/live.md:68` documents `cursor=`.
- **Repro:** Two Chrome tabs on `/live`. Recorded the `/_lyn/live` requests (CDP `Network.requestWillBeSent`) and timed a +1 click in tab A.
- **Actual:**
  ```
  2 live requests in ~9 s
  Fetch /_lyn/live?channels=counter&since=106 accept=application/json
  click 0: A updated after 384ms, B after 107ms
  click 1: A updated after 1475ms, B after 929ms
  click 3: A updated after 3505ms, B after 3270ms
  ```
  Updates do arrive, including 2×50 rapid clicks that converged to 101 in both tabs. The transport is fetch polling with `since=` and an idle interval of about 4 s, not SSE. The server SSE endpoint itself works (`curl .../_lyn/live?channels=counter&cursor=0&stream=1` → `event: batch`). Headless tabs may be throttled.
- **Reproduced:** 3 runs.

### DC-21: Repeated query keys can't be read
- **Category / severity:** Doc gap, Low
- **Docs:** `docs/endpoints.md:38,45` ("maps and lists only bind to `Map`/`List` parameters").
- **Repro:** `@Route(value = "/api/qs") apiQs(List<Object> tag, String single, LynRequest req)`
- **Actual:**
  ```
  /api/qs?tag=a&tag=b&tag=c&single=x&single=y -> {"ok":false,"error":"Invalid value for 'tag': expected a List"} [400]
  /api/qs?tag[]=a&tag[]=b                     -> {"tag":null,"single":null,...} [200]
  /api/rows?page=1&page=2&per=2               -> "page":2   (last value wins silently)
  ```
- **Reproduced:** 4 requests.

### DC-22: Out-of-range numbers in RPC arguments get poor errors
- **Category / severity:** Bug, Low
- **Docs:** `docs/endpoints.md:47`: "A value that doesn't fit gets `400` with a message naming the parameter".
- **Actual:**
  ```
  {"fn":"describeArgs","args":[12345678901234567890123]}          -> {"ok":false,"error":"Invalid JSON body"} [400]
  {"fn":"typed","args":[1, 9223372036854775808, 1, true, "x", "s"]} -> {"ok":false,"error":"Invalid JSON body"} [400]
  {"fn":"describeArgs","args":[1e309]}                            -> {"ok":false,"error":"Invalid value for 'a': expected a Object"} [400]
  ```
  An integer literal outside the `long` range rejects the whole body without naming the parameter, even for an `Object` parameter.
- **Reproduced:** 3 times.

### DC-23: The JSON nesting limit is undocumented
- **Category / severity:** Doc gap, Low
- **Docs:** not documented. Only byte limits are given (`max_json_bytes`).
- **Actual:** RPC argument nested 200 deep → `200`. 255 deep → `{"ok":false,"error":"Invalid JSON body"} [400]`. The 1,000-deep document from the brief is refused with the same generic message. On `@Route` endpoints it is silently dropped instead (DC-12).
- **Reproduced:** 8 depths.

### DC-24: Missing RPC arguments silently become null, 0 or `'\0'`
- **Category / severity:** Doc gap, Low
- **Docs:** `docs/endpoints.md:47` covers only *more* arguments than declared (400).
- **Actual:** `{"fn":"typed","args":[1, 1, 1, true]}` for `typed(int i, long l, double d, boolean b, char c, String s)` gives `{"ok":true,"result":{"i":1,"l":1,"d":1.0,"b":true,"c":"\u0000","s":null}} [200]`. A missing `args` or a string `args` also calls the function (with nulls). A map `args` binds by name (`{"s":"named"}` worked), which is also undocumented.
- **Reproduced:** 3 times.

### DC-25: NaN and ±Infinity in results arrive in the browser as null
- **Category / severity:** Parity, Low
- **Docs:** `docs/browser-stdlib.md:78`: "`NaN`, `Infinity` and `-0.0` print as Java prints them."
- **Actual:**
  ```
  exprRpc("7 % 0")     -> {"value":null,"text":"NaN"}
  exprRpc("10^400")    -> {"value":null,"text":"Infinity"}
  exprRpc("-0")        -> {"value":-0.0,"text":"-0.0"}   (kept)
  ```
  A NaN or Infinity sent from server to browser becomes `null`, so `str(x)` there gives "null".
- **Reproduced:** 2 times.

### DC-26: `new HashSet<>(list)` keeps a different order on each side
- **Category / severity:** Parity, Low
- **Docs:** `docs/browser-stdlib.md:28`: "a copy without duplicates" (no order given; the docs discuss map order in detail but not set order).
- **Actual:** `str(new ArrayList<>(new HashSet<>(listOf(3, 1, 3, 2))))` → `ssr="[1, 2, 3]" browser="[3, 1, 2]" rpc="[1, 2, 3]"`.
- **Reproduced:** 2 times.

### DC-27: Upload validation errors use a different `errors` shape
- **Category / severity:** Doc gap, Low
- **Docs:** `docs/endpoints.md:54-56`: `errors` maps each field to a message string. `docs/uploads-and-storage.md:59` says only "422 otherwise".
- **Actual:**
  ```
  {"ok":false,"error":"Invalid upload: file content is text/html, which is not allowed","errors":{"file":["The file content is text/html, which is not allowed."]},...} [422]
  ```
  Here each field maps to a list of messages.
- **Reproduced:** 3 times.

### DC-28: `LynResponse.redirect` follows an external `next`
- **Category / severity:** Security, Low
- **Docs:** `docs/auth-and-middleware.md:50` uses `LynResponse.redirect("/", 302)` in the sign-in flow. `docs/auth-and-middleware.md:121` recommends `Page.redirectLocal(next)`, which only exists for pages. Nothing says `LynResponse.redirect` is unfiltered, or what an endpoint should use instead.
- **Actual:** `POST /api/login` with `next=https://evil.example/phish` (my code: `LynResponse.redirect(next, 303)`) → `303 -> https://evil.example/phish`. `Page.redirect` on a page correctly turns `https://evil.example/x`, `//evil.example/x`, `/\evil.example` and `javascript:` into `/`.
- **Reproduced:** 1 time.

### DC-29: Lyn's own JSX safety errors are reported at line 1
- **Category / severity:** Bug, Low
- **Docs:** `docs/studio-lsp-testing.md:71`: JSX errors map "to the `return` statement's first line".
- **Actual:** With `return (<div onclick={x}>a</div>);` on line 4: `index.lynj:1:1: <div onclick={...}> in <Index> would put data into an inline script ...`. `srcdoc={x}` and `<script>var n = {n};</script>` are also reported at `1:1`. The checks themselves fire correctly.
- **Reproduced:** 3 times.

### DC-30: `validate()` lengths count UTF-16 units
- **Category / severity:** Doc gap, Low
- **Docs:** `docs/endpoints.md:72`: "otherwise they compare the length."
- **Actual:** `note = "👩‍💻👩‍💻"` with `max:5` → `"note must be at most 5 characters"`. Two visible characters count as 10.
- **Reproduced:** 1 time.

### DC-31: How `{true}`/`{false}` render, and what `key=` does, is undocumented
- **Category / severity:** Doc gap, Low
- **Docs:** `key={...}` appears only in an example (`docs/ui-components.md:381`). Nothing covers rendering a boolean child.
- **Actual:** `[{true}]` renders `[]`, while `str(true)` is `true`. `key` is stripped from the HTML, and keyed rows keep their DOM nodes across reorders (it works; see below). Focus in a moved row was lost: `focus kept: BODY`.
- **Reproduced:** 2 times.

---

## 3. What held up

- **Deep and heavy SSR.** Ten nested components, a 2,000-node tree 51 levels deep, an if/else-if chain over 16 values (null, String, -0.0, 49.999, 100.0001, 2^53+1, 0.1+0.2), and nested loops with `continue`/`break outer` all rendered exactly as Java runs them. Recursion depth 1,800 rendered. At 2,000+ the result is a clean `500` naming `ui/components/Tree.lynj:3 in TreeNode()` (`StackOverflowError`), and the server stayed up.
- **Server performance.** The 10k-row table (1.2 MB HTML) rendered in 86–189 ms, the 2,000-node tree page in 8–54 ms. 200 sequential RPCs took 0.21 s, 200 RPCs on 20 threads 0.12 s, and 4 × 50-call batches 6 ms. Parsing a 570 KB CSV with 30,000 multiline quoted rows took 30 ms, a 100 KB expression 10 ms. Batch limit `51 -> 413 Batch too large (max 50)`. A mixed batch returns per-call statuses (404/400/401).
- **Browser performance.** Loading 10,000 rows into state took 330 ms. Filtering to 1,687 rows took 39 ms. Sorting all 10,000 took about 300 ms. Ten keystrokes took 404 ms. 200 synchronous clicks updated correctly (qty 8 → 208).
- **Parity.** 101 expressions were compared at SSR, over RPC and in the browser. The only differences were the documented ones (whole-number doubles, int division, `int` overflow, 2^53+, `eq(1, 1.0)`, `"x" + list`) plus DC-25 and DC-26. Unicode (`straße`→`STRASSE`, `İ`, `ǅ`, final sigma, ZWJ emoji and flag lengths, combining marks), `num`/`toInt` edge cases, `sortBy` on mixed values, `TreeMap` order, map key order (`b, 10, 2`), `slice`, `range`, `Math.round(-2.5)` and `-7 % 3` all matched. In the client editor the browser totals matched the RPC totals exactly ("server agrees"), including after CSV import, reorders and edits.
- **Validation.** `validate()` messages, the `(and N more errors)` count and `fieldErrors(err)` in the browser behaved as documented. An unknown rule (`requird`) throws. `@RateLimit(max = 3, per = 60)` gave `429` on the fourth call.
- **Escaping.** No script ran for any payload in text, attributes, `data-*`, `value` or style maps, on the server or in the browser (0 alerts over 10 payloads). `href`/`src`/`action`/`formaction`/`iframe src` with `javascript:`, ` JaVaScRiPt:`, `java\tscript:`, `data:` and `vbscript:` became `about:invalid#lyn-blocked`, server side and after updates. `style={mapOf("color", "red; position: fixed")}` produced `color: red\; position: fixed` (computed `position: static`), as documented. `onclick={x}`, `srcdoc={x}` and `<script>{n}</script>` are compile errors with clear messages. 404 pages escape the path.
- **Limits and errors.** RPC bodies up to 1 MiB were accepted, and from 1,048,588 bytes on Chrome got `413 Request body too large`. Strict parameter coercion messages were correct (`expected an integer between -2147483648 and 2147483647`, `expected a boolean`, `takes 6 argument(s), got 7`, `expected a single character`). Under `--prod`, unexpected errors became `{"error":"Internal server error","ref":"..."}`, and the HTML page showed only the ref. Studio and HMR answer 404, and `/_lyn/health` hides versions.
- **Sessions, wizard and auth** (programmatic boot). Two isolated browser contexts ran the 3-step wizard at the same time with no bleed between them. Server-side validation errors, re-shown values, step guards, Back/Forward, and the final step all worked. A tampered cookie was treated as a guest. Guests on `@Auth` pages are redirected to `/login?next=%2Fmembers`. RPCs gave `401`, and a member on an admin page or RPC `403`. Logout works. CSRF checks: `Sec-Fetch-Site: cross-site`, `Origin: http://evil.example` and `Origin: null` were refused with 403, and `same-site` was allowed.
- **Uploads.** Magic bytes refused HTML posing as `.png` and an SVG. Oversize files were refused, and `safeFilename()` stripped `../../etc/passwd.png` → `passwd.png` and `.htaccess` → `htaccess`. `call()` set `.loading`, `.status`, `.data` and `.error` correctly for success and 422.
- **Chained calls.** A handler doing `reserve` → state update → `confirm` → replaying `confirm` raised the right 409 into `catch` (`err.getMessage()` = "unknown or used token"). A thrown `HttpError(…, 422)` arrived as "n must be positive".
- **Keyed lists.** Moving and re-sorting rows kept each row's DOM node (`3=k3 4=k4 1=k1 2=k2`).

## 4. Not tested

- **`context()` across islands, SPA `<a>` link navigation and `navigate()`:** not tested, for lack of time. I only used form posts and history.back/forward.
- **Database (`LynDb`), cache stores, queue/schedule, mail, microservices, Spring/Servlet, Admin console, LSP, HMR:** outside the brief's focus, and they need external services.
- **`lynj compile --js`:** not used. I only inspected the JavaScript the browser receives over HTTP.
- **Upload progress percentages:** the upload went from 0% to done instantly on loopback, so intermediate progress values weren't observable.
- **JDK 8:** only JDK 17 was used.

## 5. Environment

- macOS 26.7.1 (ProductVersion), Apple Silicon
- `lyn-java 0.1.0 (Java 17.0.19)` (`bin/lynj version`), OpenJDK 17.0.19 Homebrew
- Framework commit `784db46c906dfd6d2c4c6c22d2c20600a884c141`, jar built with `mvn -q package -DskipTests`
- Node v24.11.0, Google Chrome 159.0.8154.60 (headless, CDP), Python 3.15, curl
- Ports used: 9210 (`lynj serve`), 9211 (probe app), 9212 (programmatic boot), 9213 (`--prod`), 9218/9219 (Chrome DevTools). All were stopped at the end.

## 6. Reading log

Framework files opened, in order:

1. `README.md`
2. `llms.txt`
3. `SECURITY.md`
4. `docs/getting-started.md`
5. `docs/cli.md`
6. `docs/components.md`
7. `docs/pages.md`
8. `docs/browser-stdlib.md`
9. `docs/context.md`
10. `docs/snippets.md`
11. `docs/endpoints.md`
12. `docs/auth-and-middleware.md`
13. `docs/live.md`
14. `docs/uploads-and-storage.md`
15. `docs/studio-lsp-testing.md`
16. `docs/database.md`
17. `docs/cache.md`
18. `docs/ui-components.md` (headings, lines 1–140)

I also grepped across `README.md`, `llms.txt` and `docs/*.md` for API names and line references. There is no `CHANGELOG*`.

One rule slip: to find where to write this report I ran `ls lyn-java-wt/feedback`. It printed the names `feedback1.md`, `feedback2.md`, `hardening-baseline.md`, `hardening-round2.md`, `probes`. I did not open any of them. I did not open, list or search `src/`, `runtime/`, `test/`, `examples/` or build output.
