# Microservices RPC Mesh & `--split` (`LynService`)

Offload heavy server functions to dedicated Lyn Java instances (or any Lyn PHP / Rails / Go / Perl service speaking the `/_lyn/rpc` JSON contract) with HMAC-SHA256 request signing over Java's built-in `HttpURLConnection`.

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
  ./bin/lynj serve ./app --port 8084 --split=billing=http://127.0.0.1:9001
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
