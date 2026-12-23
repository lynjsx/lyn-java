# Microservices RPC Mesh & `--split` (`LynService`)

Offload heavy server functions to dedicated Lyn Java instances (or any Lyn PHP / Rails / Go / Perl service speaking the `/_lyn/rpc` JSON contract) with HMAC-SHA256 request signing over Java's built-in `HttpURLConnection`.

## Moving functions to their own process (`@Service`)

```java
@Service("billing")
@Auth
public Map<String, Object> charge(int amount) {
    return mapOf("by", get(LynAuth.user(), "name"), "amount", amount);
}
```

```bash
lynj split:plan                # billing: charge()
lynj serve                     # one process: charge() is an ordinary function
lynj serve --split             # a process per service, started and stopped with this one
lynj serve --split=billing=http://10.0.0.5:9001   # billing runs on another machine
```

The browser code doesn't change: its call goes to the gateway, which checks the guards, rate limit and middleware and sends it on, signed, with the signed-in user (when it is a map). The node checks `@Auth` and `@Permission` again; `HttpError` and `ValidationError` reach the browser as usual.

```bash
# The same on another machine, with the same code
LYN_SERVICE=billing LYN_SERVICE_SECRET=shared-secret lynj serve . --service --port 9001 --prod
```

Only browser calls are sent on. Server code that calls `charge(5)` runs it where it is; use `LynService.call("billing", "charge", listOf(5))` to run it on the node.

## Live events between processes

```java
// app/AppSetup.java, on every node
LynCache.use(new LynCache.RedisStore("127.0.0.1", 6379, null, "shop:"));
LiveHub.global().shareThrough(LynCache.store());
```

Now `liveNotify("notes")` on one node, or in `lynj queue:work`, updates `live()` on all of them. On one machine a `FileStore` directory works too. When the store can't be reached, also while the app starts, each node goes on with its own events and says so on the terminal; it shares them again once the store is back.

## Registering & Calling Remote Services

```java
import dev.lyn.service.LynService;
import java.util.Arrays;

LynService.register("billing", "http://127.0.0.1:9001", LynEnv.require("LYN_SERVICE_SECRET"));
LynService.register("search",  "http://127.0.0.1:9002", LynEnv.require("LYN_SERVICE_SECRET"));

// Invoke remote server function over signed POST /_lyn/rpc
Object invoice = LynService.call("billing", "createInvoice", Arrays.asList("acct_42", 4900));
```

Every outbound request carries:
- `Content-Type: application/json`
- `X-Lyn-Rpc: 1`
- `X-Lyn-Service-Ts: <unix-seconds>`
- `X-Lyn-Service-Sig-V3: <hmac-sha256-hex>` (computed over `<ts>.POST.<rpc path>.<exact JSON body>`, so it covers the method and path too)
- `X-Lyn-Service-Sig-V2: <hmac-sha256-hex>` (over `<ts>.<exact JSON body>`; sent for older lyn-java nodes, no longer accepted on its own)
- `X-Lyn-Service-Sig: <hmac-sha256-hex>` (legacy, body only, kept for other Lyn ports)

## Verifying Signatures on Worker Services

Start a worker as a **service node** and Lyn verifies every call itself:

```bash
LYN_SERVICE_SECRET=shared-secret ./bin/lynj serve ./services/billing --port 9001 --service
```

`--service` (or `"service_only": true` in `lyn.json`) makes `/_lyn/rpc` refuse any call without a valid `X-Lyn-Service-Sig-V3` (`401`). Upgrade callers and service nodes together: a node on this version refuses V2-only calls. Each signature is accepted once, so a captured request can't be replayed. The node won't start without `LYN_SERVICE_SECRET` (process environment or `.env`).

On any node that has `LYN_SERVICE_SECRET`, a request that carries a signature is checked even without `--service`. A bad or replayed signature gets `401`. Calls from other Lyn ports that send only the legacy `X-Lyn-Service-Sig` are checked against the body (legacy signatures can't be protected against replay). Unsigned browser RPC is unaffected on such nodes.

You can also check signatures yourself in middleware, for example on a node that serves both browsers and services:

```java
String secret = LynEnv.require("LYN_SERVICE_SECRET");

app.use((req, next) -> {
    if (req.path.equals("/_lyn/rpc")) {
        // V2: signature + timestamp within 5 minutes, each signature accepted once (no replays)
        if (!LynService.verifyRequest(req, secret, 300)) {
            return LynResponse.json(mapOf("ok", false, "error", "Invalid service signature"), 401);
        }
    }
    return next.apply(req);
});
```

`LynService.verifySignature(body, sig, secret)` still checks the legacy body-only signature, but a captured legacy request can be replayed. Use `verifyRequest`.

## Splitting Services via CLI (`--split`)

Launch a primary gateway instance wired to split backend instances in one command:

```bash
# Terminal 1: dedicated billing worker (refuses unsigned calls)
LYN_SERVICE_SECRET=shared-secret \
  ./bin/lynj serve ./services/billing --port 9001 --service

# Terminal 2: primary app routing billing calls to port 9001
LYN_SERVICE_SECRET=shared-secret \
  ./bin/lynj serve ./app --port 8080 --split=billing=http://127.0.0.1:9001
```

## Domain Event Bus (`LynEvents`)

Decouple internal modules inside a monolith or worker service with `LynEvents`:

```java
LynEvents.on("task.completed", payload -> {
    LynQueue.dispatch("notify_owner", payload);
});

LynEvents.once("app.booted", payload -> {
    System.out.println("App booted!");
});

LynEvents.emit("task.completed", mapOf("taskId", "t4"));
```
