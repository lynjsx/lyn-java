# HTTP Endpoints, Validation & Server RPCs

A public lowercase method that browser code calls is a server RPC (`POST /_lyn/rpc`). Adding `@Route(...)` exposes it as an HTTP REST / JSON / multipart endpoint instead.

## JSON & REST Endpoints (`@Route`)

```java
// ui/api/endpoints.lynj

@Route("/api/stats")
public Map<String, Object> stats() {
    return TaskBoardStore.stats();
}

@Route(value = "/api/tasks/:id", methods = {"GET"})
public Map<String, Object> showTask(String id) {
    Map<String, Object> t = LynDb.table("tasks").where("id", id).first();
    if (t == null) {
        throw new LynErrors.HttpError("Task not found", 404);
    }
    return t;
}

@Route(value = "/api/tasks", methods = {"POST"})
public LynResponse createTaskEndpoint(LynRequest req) {
    Map<String, Object> body = req.jsonMap();
    validate(body, stringMap("title", "required|min:2|max:120"));
    Long id = LynDb.table("tasks").insert(mapOf("title", body.get("title"), "col", "todo"));
    return LynResponse.json(mapOf("ok", true, "id", id), 201);
}
```

### Parameter Injection Rules

`LynApp` automatically binds method parameters in order of priority:
1. `LynRequest req` (or parameter named `req`/`request`) receives the full request object, over HTTP and over RPC alike (an RPC call's arguments fill the other parameters).
2. Named path parameters (`:id`, `*slug`) from `@Route`, coerced automatically to `String`, `int`, `long`, `double`, or `boolean`.
3. Query parameters, JSON body fields, or form fields matching the parameter name.

A key that repeats in the query string or a URL-encoded form (`?tag=a&tag=b`, or `?tag[]=a&tag[]=b`) fills a `List` or
`Set` parameter with every value, in order; a single value gives a one-element list. A scalar parameter (`String`,
`int`, ...) gets the last value, and so does `req.query("tag")`; `req.queryValues("tag")` and `req.paramValues("tag")`
return them all:

```java
@Route("/api/search")
public Map<String, Object> search(List<Object> tag, String sort) {   // /api/search?tag=a&tag=b&sort=new
    return mapOf("tags", tag, "sort", sort);                         // {"tags": ["a", "b"], "sort": "new"}
}
```

### JSON Bodies

A request with a JSON `Content-Type` must carry valid JSON: a body that doesn't parse, or nests more than 256 arrays and
objects deep, is refused with `400 {"ok": false, "error": "Invalid JSON body"}` before the endpoint runs, as RPC calls
are. `req.json()` returns the parsed value (`null` for an empty body) and `req.jsonMap()` the object (empty for an empty
body); `jsonMap()` of JSON that is not an object (`[1, 2]`) is a `400` too. The size limit is `max_json_bytes`
(`413` beyond it).

Integers keep their exact value: up to `long`'s range they are `Integer` or `Long`, beyond it `BigInteger`, which only a
`BigInteger`, `BigDecimal`, `Number`, `Object` or `String` parameter accepts (a `long` parameter answers `400` naming the
parameter and its range). `1e309` and other numbers too large for a `double` are refused as not finite. JSON has no
`NaN` or `Infinity`: a result holding them is written with `null` in their place.

Conversion is strict, for endpoints and RPC alike:
- integers must be whole and fit the type (`4294967297` is not silently turned into `1` for an `int`);
- decimals must be finite;
- booleans accept `true/false/1/0/yes/no/on/off`;
- a `char` needs exactly one character;
- maps and lists only bind to `Map`/`List` parameters.

A value that doesn't fit gets `400` with a message naming the parameter, and so does an RPC call with more arguments than the function declares. An RPC call's `args` is a list (by position) or an object (by parameter name, `{"fn": "rename", "args": {"id": "t4", "name": "Ada"}}`); anything else is a `400`. A parameter the call leaves out gets its default: `null` for objects, `0`, `false` or `'\0'` for primitives. Check for missing values yourself, or with `validate(...)`, when they matter. Unexpected server errors return `500` with `"error": "Internal server error"` and a `"ref"` that matches the stack trace Lyn writes to stderr.

## Validation (`validate()`)

`validate(data, rules)` checks every rule and throws `LynErrors.ValidationError`, which is automatically serialized to HTTP `422`:

```json
{"ok": false, "error": "email must be a valid email (and 1 more error)",
 "errors": {"email": "email must be a valid email", "role": "role is required"},
 "data": {"errors": {"email": "email must be a valid email", "role": "role is required"}}}
```

`error` is the first problem, plus how many more there are; `errors` (and `data.errors`, where the browser runtime reads them, as in Lyn for PHP) has one message per field. In a browser handler, `err.getMessage()` is that first problem and `fieldErrors(err)` the per-field map (see [Components & State](components.md#zero-asyncawait-server-calls)). With `call(...)`, the call's `.code` is `422` and its `.errorData` is the `data` object, so `get(get(c.errorData, "errors"), "email")` is the email field's message (see [`call()`](components.md#reactive-http--uploads-call)). `new LynErrors.ValidationError(errorsMap)` builds the same message from your own map.

```java
validate(
    mapOf("email", email, "role", role, "age", age),
    stringMap(
        "email", "required|email|max:160",
        "role",  "required|in:admin,editor,viewer",
        "age",   "int"
    )
);
```

Supported rules: `required`, `nullable`, `string`, `email`, `int` (or `integer`), `numeric`, `min:N`, `max:N`, `in:a,b,c`. With `int`/`integer`/`numeric` (or a numeric value), `min`/`max` compare the number; otherwise they compare the length, counted as Java counts `String.length()`: in UTF-16 code units, so an emoji outside the Basic Multilingual Plane counts 2 and `"👩‍💻"` (three code points joined) counts 5. An unknown rule (a typo such as `requird`) throws `IllegalArgumentException` instead of passing silently. `email` accepts at most 254 characters.

Numbers sent as text are refused with `400` when they are longer than 1,000 characters or have an exponent beyond ±1,000, and a form may have up to 10,000 fields.

## Auth & Rate Limiting (`@Auth`, `@RateLimit`)

```java
@Auth
@RateLimit(max = 20, per = 60)
public Map<String, Object> createProject(String name) {
    Object user = ComponentContext.current().user();
    return mapOf("owner", user, "name", name);
}
```

- `@Auth` returns HTTP `401` when `req.user == null` (or delegates to a custom `project.serverRegistry().setAuthChecker(...)` returning `403` for role/ability checks). The same check applies to RPCs, `@Route` endpoints, and `@Auth` page components.
- `@RateLimit(max = N, per = S)` enforces a thread-safe per-IP sliding window and returns HTTP `429` when exceeded, on RPCs, `@Route` endpoints and page components alike. Limits key on the client address: the socket address, or, when the connection comes from a proxy listed in `trusted_proxies` (`lyn.json`) or `LYN_TRUSTED_PROXIES`, the address it reports in `X-Forwarded-For`. `X-Forwarded-For` from anyone else is ignored. All addresses of one IPv6 /64 share a bucket. With several nodes, use a shared [`LynCache`](cache.md#limits-shared-by-several-nodes) store so they count together.

## What Is Callable from the Browser

```java
@Auth
public Map<String, Object> checkout(String cartId) { return chargeCard(currentUserId(), total(cartId)); } // RPC: a button calls it
public Map<String, Object> rebuildIndex() { /* ... */ }        // no browser code calls it: not on /_lyn/rpc
private Map<String, Object> chargeCard(String userId, int cents) { /* server-only helper */ }

@Route("/api/stats")
public Map<String, Object> stats() { /* ... */ }               // GET /api/stats only, never /_lyn/rpc

@Admin(group = "Ops")
public String purgeCache() { /* ... */ }                       // admin console only

public LynNode Cart(String cartId) {
    return (<button onClick={() -> { checkout(cartId); }}>Pay</button>);
}
```

| Function | Reached at |
| --- | --- |
| public, called by a handler, `call(() -> ...)` or `live(..., fn())` | `/_lyn/rpc` |
| public, called by no browser code | signed mesh calls (`LynService.call`), your server code, tests |
| `@Route(...)` | its route (a handler calling it by name is a compile error) |
| `@Admin` with no browser caller | `/_lyn/admin` |
| `private` / `protected` | your server code (a handler calling it is a compile error) |

`lynj list` shows the RPCs, and the mesh-only functions apart.

## Redirects

`LynResponse.redirect(url, status)` sends the browser wherever `url` says, another site included. For a destination the
visitor supplied (a `?next=` after sign-in), use `LynResponse.redirectLocal(next, 303)`: it follows paths on your site
only and sends `/` (or the fallback you pass, `redirectLocal(next, "/home", 303)`) for anything else, so it can't be
an open redirect:

```java
@Route(value = "/api/login", methods = {"POST"})
public LynResponse login(String email, String password, String next) {
    // ... check the password, start the session ...
    return LynResponse.redirectLocal(next, 303);     // "/dashboard" yes; "https://evil.example", "//evil.example" no
}
```

## Multipart File Uploads

```java
@Route(value = "/api/upload", methods = {"POST"})
public Map<String, Object> upload(LynRequest req) {
    UploadedFile file = req.file("file");
    if (file == null) {
        throw new LynErrors.HttpError("Missing file field", 400);
    }
    // safeFilename(): basename only, no traversal or control characters. Use it whenever the name touches a path.
    String key = "uploads/" + System.currentTimeMillis() + "-" + file.safeFilename();
    LynStorage.disk("local").put(key, file.bytes);
    return mapOf("ok", true, "filename", file.filename, "size", file.bytes.length, "key", key);
}
```

`file.validate(maxBytes, types...)` refuses a file with `422` in the shape of `validate(...)`, except that each field
maps to a list of messages, as Lyn's other ports send upload errors:

```json
{"ok": false, "error": "Invalid upload: file content is text/html, which is not allowed",
 "errors": {"file": ["The file content is text/html, which is not allowed."]}, "data": {"errors": {"file": ["..."]}}}
```

In a browser handler, `fieldErrors(err)` gives the first message of each list, so `get(fieldErrors(err), "file")` is a
string in both cases.

## Single & Batch Server RPCs

`POST /_lyn/rpc` supports both single calls and batched calls (up to 50 per batch). Requests must carry the `X-Lyn-Rpc: 1` header, which the browser runtime, `LynAppTester.rpc()` and `LynService` send. Because a cross-site form cannot set that header, this blocks CSRF. Requests whose browser reports `Sec-Fetch-Site: cross-site` are refused with `403`, as are non-GET `@Route` requests marked that way. Set `"csrf": false` in `lyn.json` only if you enforce CSRF yourself.

```json
{ "fn": "moveTask", "args": ["t4", "done"] }
```

```json
{ "batch": [ { "fn": "moveTask", "args": ["t4", "done"] }, { "fn": "listTasks", "args": [] } ] }
```
