# HTTP Endpoints, Validation & Server RPCs

Any lowercase method in a `.lynj` file is callable as a server RPC (`POST /_lyn/rpc`). Adding `@Route(...)` exposes it directly as an HTTP REST / JSON / multipart endpoint.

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
1. `LynRequest req` (or parameter named `req`/`request`) receives the full request object.
2. Named path parameters (`:id`, `*slug`) from `@Route`, coerced automatically to `String`, `int`, `long`, `double`, or `boolean`.
3. Query parameters, JSON body fields, or form fields matching the parameter name.

Conversion is strict, for endpoints and RPC alike:
- integers must be whole and fit the type (`4294967297` is not silently turned into `1` for an `int`);
- decimals must be finite;
- booleans accept `true/false/1/0/yes/no/on/off`;
- a `char` needs exactly one character;
- maps and lists only bind to `Map`/`List` parameters.

A value that doesn't fit gets `400` with a message naming the parameter, and so does an RPC call with more arguments than the function declares. Unexpected server errors return `500` with `"error": "Internal server error"` and a `"ref"` that matches the stack trace Lyn writes to stderr.

## Validation (`validate()`)

`validate(data, rules)` checks every rule and throws `LynErrors.ValidationError`, which is automatically serialized to HTTP `422`:

```json
{"ok": false, "error": "email must be a valid email (and 1 more error)",
 "errors": {"email": "email must be a valid email", "role": "role is required"},
 "data": {"errors": {"email": "email must be a valid email", "role": "role is required"}}}
```

`error` is the first problem, plus how many more there are; `errors` (and `data.errors`, where the browser runtime reads them, as in Lyn for PHP) has one message per field. In a browser handler, `err.getMessage()` is that first problem and `fieldErrors(err)` the per-field map (see [Components & State](components.md#zero-asyncawait-server-calls)). `new LynErrors.ValidationError(errorsMap)` builds the same message from your own map.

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

Supported rules: `required`, `nullable`, `string`, `email`, `int` (or `integer`), `numeric`, `min:N`, `max:N`, `in:a,b,c`. With `int`/`integer`/`numeric` (or a numeric value), `min`/`max` compare the number; otherwise they compare the length. An unknown rule (a typo such as `requird`) throws `IllegalArgumentException` instead of passing silently. `email` accepts at most 254 characters.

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

Every **public** lowercase top-level method in a `.lynj` file is a server function that browsers can call through `/_lyn/rpc`. Declare helpers `private` (or `protected`) to keep them server-only: they can still be called from your other server code, but never over RPC. Calling a private function from browser event-handler code is a compile error.

```java
private Map<String, Object> chargeCard(String userId, int cents) { /* server-only */ }

@Auth
public Map<String, Object> checkout(String cartId) { return chargeCard(currentUserId(), total(cartId)); }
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

## Single & Batch Server RPCs

`POST /_lyn/rpc` supports both single calls and batched calls (up to 50 per batch). Requests must carry the `X-Lyn-Rpc: 1` header, which the browser runtime, `LynAppTester.rpc()` and `LynService` send. Because a cross-site form cannot set that header, this blocks CSRF. Requests whose browser reports `Sec-Fetch-Site: cross-site` are refused with `403`, as are non-GET `@Route` requests marked that way. Set `"csrf": false` in `lyn.json` only if you enforce CSRF yourself.

```json
{ "fn": "moveTask", "args": ["t4", "done"] }
```

```json
{ "batch": [ { "fn": "moveTask", "args": ["t4", "done"] }, { "fn": "listTasks", "args": [] } ] }
```
