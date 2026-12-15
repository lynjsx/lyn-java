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
- `X-Lyn-Service-Sig: <hmac-sha256-hex>` (computed over the exact JSON body)

## Verifying Signatures on Worker Services

Attach a middleware on the receiving service to enforce HMAC-SHA256 authentication on `/_lyn/rpc`:

```java
String secret = LynEnv.require("LYN_SERVICE_SECRET");

app.use((req, next) -> {
    if (req.path.equals("/_lyn/rpc")) {
        String sig = req.header("x-lyn-service-sig");
        if (!LynService.verifySignature(req.rawBody(), sig, secret)) {
            return LynResponse.json(mapOf("ok", false, "error", "Invalid service signature"), 401);
        }
    }
    return next.apply(req);
});
```

## Splitting Services via CLI (`--split`)

Launch a primary gateway instance wired to split backend instances in one command:

```bash
# Terminal 1: dedicated billing worker
./bin/lynj serve ./services/billing --port 9001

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
