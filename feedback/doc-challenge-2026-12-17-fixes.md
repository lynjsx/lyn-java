# Lyn Java: fixes for the docs-only challenge (2026-12-17)

Fixes for the 31 findings in [doc-challenge-2026-12-17.md](doc-challenge-2026-12-17.md). Every finding was reproduced
first. Each fix has a regression test in `src/test/java/dev/lyn/DocChallengeTest.java` (suite group "Doc challenge
2026-12-17"), which also serves `test/fixtures/doc-challenge` over HTTP and to Node (`test/node_doc_challenge_test.mjs`,
on the repo's `test/dom_shim.mjs`). Handler statements are checked differentially: each case is compiled by javac and
by `JavaToJs`, both are run, and the results compared.

| Status | Count |
|---|---|
| Fixed | 23 |
| Doc fixed | 8 |
| Not a bug | 0 |
| Left open | 0 |

## Findings

| ID | Status | What was done | Files | Test |
|---|---|---|---|---|
| DC-01 | Fixed | `JavaToJs` translates handler statements one by one: declarations of any type (generics, arrays, `final`, `var`, several names, uninitialized), `if`/`else`, `for`, for-each, `while`, `do`/`while`, `switch` (labels, `case A, B`, arrow cases), labels, `break`/`continue`, `try` with several clauses and `finally`, casts. What it can't translate is an `UnsupportedCode` reported by check/compile/serve at its line, never copied into the page | `compiler/JavaToJs.java`, `runtime/java.js` | `statementParity`, `unsupportedCodeIsACompileError`, Node E2E `loops` |
| DC-02 | Fixed | Reference casts (`(List<Object>) get(rec, "tags")`) are accepted and vanish in the browser; documented with an example | `JavaToJs.java`, `docs/browser-stdlib.md` | `statementParity` (cast cases), fixture `#tags` |
| DC-03 | Fixed | Browser `concat(list, item)` appends `item` as one element, as `LynBase.concat` does | `runtime/java.js` | `statementParity` (`concat(listOf(listOf(1)), listOf(2, 3))`) |
| DC-04 | Fixed | A plain local that island code reads is sent with the island's state (JSX-valued locals become derived values) | `compiler/JavaEmitter.java` | `fixtureOverHttp` (`"ids"` in state), Node E2E `#ids` |
| DC-05 | Fixed | `<table>` children other than caption/colgroup/col/thead/tbody/tfoot are wrapped in a `<tbody>` at compile time, as the HTML parser would | `compiler/JsxParser.java` | `fixtureOverHttp`, Node E2E `more` |
| DC-06 | Fixed | Children between a component's tags compile to a `LynNode` (`rawHtml("" + ...)`), for elements, several elements and text | `JavaEmitter.java`, `docs/components.md` | `fixtureOverHttp` (`/islands`), Node E2E |
| DC-07 | Fixed | `state(...)`/`context(...)`/`live(...)`/`call(...)` are recognised over several lines (and with U+2028 in them): `Analyzer.isWholeCall` replaces a non-DOTALL regex | `compiler/Analyzer.java`, `JavaEmitter.java` | `fixtureOverHttp` (multi-line `state(\n 0)`) |
| DC-08 | Doc fixed | The docs said `split(sep, s)`; the helper is `split(s, sep)`, literal, keeps empty parts. Documented that and `s.split(regex)` | `docs/browser-stdlib.md`, `llms.txt` | `statementParity` (`"a,b,,".split(",")`) |
| DC-09 | Fixed | `sort(list)` is natural order on both sides (numbers by value and before text, text by `compareTo`) | `runtime/LynBase.java`, `runtime/java.js`, `docs/browser-stdlib.md` | `statementParity` (three `sort` cases), `ParityTest` |
| DC-10 | Doc fixed | `Page.query(...)` already existed but pages.md didn't mention it. Documented it with `Page.path()`; added `Page.request()` and a `LynRequest` page parameter for headers and cookies | `runtime/Page.java`, `LynBase.java` (`_prop`), `http/LynApp.java`, `docs/pages.md` | `fixtureOverHttp` (`/request?q=...`) |
| DC-11 | Fixed | `src/AppSetup.java` (`dev.lyn.compiled.AppSetup`, or the class `lyn.json` names as `"bootstrap"`) with `public static void configure(LynApp app)` runs once when the `LynApp` starts, `lynj serve` included; `DevServer`'s `quiet` documented | `http/LynApp.java`, `LynConfig.java`, `LynProject.java` (`projectClass`), `docs/getting-started.md`, `docs/auth-and-middleware.md` | `fixtureOverHttp` (`X-App-Setup: ran`) |
| DC-12 | Fixed | `LynRequest.json()` throws `HttpError` 400 "Invalid JSON body" for malformed or too-deep JSON; `jsonMap()` is a 400 for JSON that isn't an object; a JSON request to a `@Route` endpoint is checked before the endpoint runs | `http/LynRequest.java`, `http/LynApp.java`, `docs/endpoints.md` | `jsonAndArguments`, `fixtureOverHttp` (3 bodies x endpoint, raw-text endpoint, RPC) |
| DC-13 | Fixed | `<textarea value={x}>` (and `defaultValue`) renders `x` as the textarea's content, escaped, on static and interactive paths | `JavaEmitter.java`, `LynBase.java` (`_textareaValue`) | `fixtureOverHttp`, Node E2E (`#body`, typing) |
| DC-14 | Fixed | A prop already of the parameter's type passes as it is (NaN, Infinity). A wrong prop type from the page's own code is a 500 naming the prop; text from the URL that doesn't parse (`/items/abc`) stays a 400 | `LynBase.java` (`_prop`), `ServerRegistry.java` (`boxed`) | `fixtureOverHttp` (`/nan`, `/items/abc`) |
| DC-15 | Fixed | `LynProject` analyzes every file first; a handler's call to a public server function of any file compiles to `__lyn.callServer` | `LynProject.java`, `compiler/FileCompiler.java`, `Analyzer.java` (`linkProject`), `compiler/JsEmitter.java` | Node E2E `remote` (`addOnServer` in `ui/api/endpoints.lynj`) |
| DC-16 | Fixed | Locals and lambda parameters named like generated code (`s`, `p`, `e`, `el`) or JavaScript words (`function`, `in`, `delete`, ...) are renamed | `JavaToJs.java` | `statementParity` (three name cases), Node E2E (`Map s`) |
| DC-17 | Fixed | Java String/List/Map methods go through `__pe.jv.call`; `Integer`/`Long`/`Double`/`Boolean`/`Character`/`Objects`/`Collections`/`Arrays`/`Math`/`System` statics and constants translate; `String.format`, streams, method references, unknown names and server-only helpers are compile errors at their line | `JavaToJs.java`, `JsEmitter.java`, `runtime/java.js` | `statementParity`, `unsupportedCodeIsACompileError` (10 cases), Node E2E `parse`/`bad` |
| DC-18 | Fixed | Over RPC a `LynRequest` parameter gets the request; the call's arguments fill the other parameters | `runtime/ServerRegistry.java`, `http/LynApp.java` | `fixtureOverHttp` (`whoCalls`, `jsonEndpoint`) |
| DC-19 | Fixed | A helper in `src/` (or `ui/`) without a `package` is a compile error at that file saying what to write; documented `package dev.lyn.compiled;` and `import app.*;` | `LynProject.java` (`checkHelperPackage`), `docs/getting-started.md`, `llms.txt` | `helperWithoutPackage` |
| DC-20 | Doc fixed | live.md said SSE; the browser polls with `fetch` (`since=`, ETag 304, 1.5 to 10 s backoff). SSE is documented as the endpoint's mode for other clients | `docs/live.md`, `README.md`, `llms.txt` | n/a (docs) |
| DC-21 | Fixed | Repeated keys (`tag=a&tag=b`, `tag[]=a&tag[]=b`) in the query or a URL-encoded form fill `List`/`Set` parameters; scalars keep the last value (documented); `req.queryValues`/`paramValues` added | `http/LynRequest.java`, `http/LynApp.java`, `docs/endpoints.md` | `fixtureOverHttp` (`/api/qs` x3) |
| DC-22 | Fixed | Integers past `long` parse as `BigInteger` (exact, written back exactly) and bind only where they fit, else a 400 naming the parameter and its range; non-finite numbers are refused for every parameter type | `json/LynJson.java`, `runtime/ServerRegistry.java` | `jsonAndArguments`, `fixtureOverHttp` (4 RPC cases) |
| DC-23 | Doc fixed | The 256-level nesting limit and its 400 are documented; endpoints now give the same 400 as RPC (DC-12) | `docs/endpoints.md` | `fixtureOverHttp` (300 deep) |
| DC-24 | Fixed | `args` that is neither a list nor an object is a 400; defaults for missing arguments and named arguments are documented | `http/LynApp.java`, `docs/endpoints.md` | `fixtureOverHttp` (3 cases) |
| DC-25 | Doc fixed | JSON has no NaN or Infinity; documented that values the server sends arrive as `null` (and how to send them as text) | `docs/browser-stdlib.md`, `docs/endpoints.md` | n/a (docs; `LynJson` behaviour unchanged) |
| DC-26 | Fixed | `new TreeSet<>(list)` sorts in the browser too; HashSet order documented, with `LinkedHashSet`/`TreeSet` for an order both sides share | `JavaToJs.java`, `docs/browser-stdlib.md` | `statementParity` (TreeSet case) |
| DC-27 | Doc fixed | Upload errors' list-per-field shape (shared with Lyn's other ports) is documented, with how `fieldErrors` reads it | `docs/endpoints.md` | n/a (docs) |
| DC-28 | Fixed | `LynResponse.redirectLocal(next[, fallback], status)` follows same-site paths only; docs say `LynResponse.redirect` is unfiltered and show `redirectLocal` in the sign-in flow | `http/LynResponse.java`, `docs/endpoints.md`, `docs/auth-and-middleware.md` | `fixtureOverHttp` (5 `next` values) |
| DC-29 | Fixed | `onclick={...}`, `srcdoc={...}` and expressions in `<script>` are reported at their line and column | `compiler/Analyzer.java` | `jsxErrorLines` |
| DC-30 | Doc fixed | `min`/`max` length counts UTF-16 code units, as `String.length()`; documented with the emoji example | `docs/endpoints.md` | n/a (docs) |
| DC-31 | Doc fixed | Documented `{true}`/`{false}` (render nothing) and `key=`. Also fixed the focus loss it found: a keyed row that moves keeps its focus and caret | `docs/components.md`, `runtime/blocks.js` | Node E2E (focused `#in-x` moved by `rotate`) |

Island isolation (cross-port decision 2): each component's code is now a `<script data-lyn-components>` of its own (the
Java helpers another), so one that fails to parse stops only that component, and `hydrateAll` reports an island that
fails to start (`[Lyn] <Name> hydrating failed`) and goes on with the others (`runtime/lyn.js`,
`runtime/BrowserRuntime.java`, `LynProject.runtimeScriptsForCtx`). Tested in `fixtureOverHttp` (one `register` per
script) and the Node E2E (`/islands` with a throwing island placed first).

Three existing expectations changed with the behaviour: `new IllegalArgumentException("bad")` now emits
`__pe.jv.exc("IllegalArgumentException", "bad")` (LynJavaTestSuite, beginner guards), an `onclick={u}` error is reported at
the attribute's line 10 instead of the component's line 8 (LynJavaTestSuite, source mapping), and a function a file
compiled alone doesn't define is emitted as a server call (CompilerCoverageTest).

Each fix was checked against its repro first. The statement cases were also run through the `JavaToJs` of
`origin/main`, which copies the Java into the handler as it is (`for(int i = 0; ...)`), so `statementParity` fails there.

## Upgrade notes

- **`lynj check` reports more.** Browser code that used to pass and then failed in the browser is now a compile error at
  its line: names the browser has no value for, server-only helpers (`rawHtml`, `validate`, `env`, ...), streams,
  method references, `String.format`, `synchronized`, try-with-resources, anonymous classes, and calls to server
  functions in markup an island re-renders (call them in a handler, or compute the value before `return`).
- **`sort(list)` is natural order** on the server and in the browser (`[1, 9, 10, 100]`, numbers before text). It was
  text order (`[1, 10, 100, 9]`). Pass a comparator for any other order.
- **`concat(list, item)` in the browser** appends a list `item` as one element, as the server always did.
- **Catch clauses filter by type in the browser.** An exception that browser code throws (`new X(...)`,
  `Integer.parseInt`) is caught only by a clause for its type or a supertype; before, every clause caught everything.
  Errors the browser raises itself (a failed server call, a `TypeError`) are still caught by any clause.
- **Malformed JSON is a 400.** `LynRequest.json()`/`jsonMap()` throw `HttpError` 400 instead of returning `null`/an
  empty map, `jsonMap()` of a JSON array is a 400, and a JSON request to a `@Route` endpoint is checked before the
  endpoint runs.
- **Integers past `long`** in JSON arrive as `BigInteger` (they were a 400 "Invalid JSON body").
- **RPC `args`** must be a list or an object; a string or number is a 400.
- **Repeated query/form keys** bind to `List`/`Set` parameters (they were a 400).
- **Props:** a prop of a type the parameter can't take, passed by the page's own code, is a 500 naming the prop (it was a
  400 JSON response); NaN and Infinity props render.
- **HTML changes:** `<textarea value={x}>` renders `x` as the content; rows written directly in `<table>` are inside a
  `<tbody>` in the server HTML (a CSS selector `table > tr` no longer matches); each component's script is a separate
  `<script data-lyn-components>`.
- **`src/AppSetup.java`** (`dev.lyn.compiled.AppSetup`) with a static `configure(LynApp)` now runs when the app starts.
- **A helper class in `src/` or `ui/` without a `package`** is a compile error, even when no `.lynj` file uses it (it
  could never be used from one). Add `package dev.lyn.compiled;`.

## Needs a shared runtime change

None. The shared files (`call.js`, `components.js`, `context.js`, `live.js`, `server.js`) were not edited. DC-20 is a
documentation fix: `live.js` polls as designed, and the docs now say so. Island isolation is in Java's own `lyn.js`
(`hydrateAll` contains a failing island) and in how Java writes component scripts.

## Left open

None.
