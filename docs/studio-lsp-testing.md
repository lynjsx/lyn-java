# Lyn Studio, LSP 3.17 & Testing (`LynAppTester`)

Lyn Java ships with the same built-in developer experience shared across the LynJSX ecosystem: **Lyn Studio**, a zero-dependency **LSP 3.17 language server**, and **`LynAppTester`**.

## Lyn Studio (`/_lyn/studio`)

Enabled automatically in development (`"studio": true` in `lyn.json`), Lyn Studio gives you 6 live inspection tabs.

Studio is a development tool and exposes your routes, environment and RPC playground, so it is locked down:
- it is served only in dev mode. `LYN_ENV=production` and `lynj serve --prod` turn it off, whatever `lyn.json` says;
- only a local developer can open it: the connection must come from loopback (`127.0.0.1`, `::1`), the `Host` header must be `localhost`, `*.localhost`, `127.x.x.x` or `[::1]` (this blocks DNS-rebinding pages), and the request must not carry proxy headers (`Forwarded`, `X-Forwarded-For`, `X-Forwarded-Host`, `X-Real-IP`), because a reverse proxy on the same machine makes every visitor look local. Add other dev host names to `"studio_hosts"`, or set `"studio_remote": true` for a dev container you reach over the network (that lifts all three checks);
- its actions (`POST`) require the `X-Lyn-Studio: 1` header the Studio UI sends, and cross-site requests are refused (in tests, use `LynAppTester.studioPost(...)`).

The tabs:

1. **Overview**: Host Java version, `.lynj` counts, static vs interactive component breakdown, live cursor, and **redacted environment variables** (names containing `SECRET`, `TOKEN`, `PASS`, `PWD`, `KEY`, `AUTH`, `DSN`, `SALT`, `SESSION`, … are masked, and so are credentials inside any URL value, such as `postgres://user:••••@db`).
2. **Routes & RPC**: Inspect every file-based & `@Route` page, JSON endpoint, and test server functions live inside the **RPC Playground**.
3. **Live Hub**: Monitor channels/events and broadcast test notifications directly to open browser tabs.
4. **Jobs & Queue**: Inspect `LynQueue` counts (`queued`, `running`, `completed`, `failed`), live percentages, and recent job messages.
5. **Profiler**: View recent HTTP/RPC request durations (ms) and clear logs.
6. **Diagnostics**: View exact emitted JS byte size, tree-shaken runtime modules, and `__pe.jv` helpers per `.lynj` file.

## Built-in LSP 3.17 Server (`lynj lsp`)

Point VS Code, Neovim, Helix, IntelliJ LSP4IJ, or Emacs `eglot` at `./bin/lynj lsp` for:
- Real-time `.lynj` JSX & Java compiler diagnostics (`textDocument/publishDiagnostics`)
- Document outline symbols for Components, `@Route` endpoints, and server functions (`textDocument/documentSymbol`)
- Autocompletion for `state`, `call`, `live`, `context`, `navigate`, `zIndexNext`, `Page.*`, `validate`, `@Route`, `@Auth`, `@RateLimit`
- Markdown hover documentation (`textDocument/hover`)

## Testing with `LynAppTester`

Test full-stack pages, RPCs, validation errors, auth guards, `live()` ETag/SSE responses, and multipart file uploads in-process in milliseconds (works with JUnit 4, JUnit 5, TestNG, or plain Java `main`):

```java
import dev.lyn.testing.LynAppTester;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.*;

LynAppTester app = LynAppTester.fromDir(Paths.get("examples/taskboard"));

// 1. SSR HTML check
app.get("/")
   .assertOk()
   .assertSee("TaskBoard")
   .assertSee("data-pe-comp=\"TaskBoard\"");

// 2. Server RPC + Validation (422)
app.rpc("createTask", "X", "high")
   .assertStatus(422)
   .assertJsonPath("ok", false);

app.rpc("createTask", "Ship Java 8 support", "high")
   .assertOk()
   .assertJsonPath("ok", true)
   .assertJsonPath("result.title", "Ship Java 8 support");

// 3. Authenticated request
app.actingAs(Collections.singletonMap("role", "admin"))
   .get("/_lyn/health")
   .assertOk()
   .assertJsonPath("framework", "lyn-java");

// 4. Multipart upload
app.postMultipart("/api/upload", null, "file", "spec.txt", "text/plain",
        "hello world".getBytes(StandardCharsets.UTF_8))
   .assertOk()
   .assertJsonPath("ok", true)
   .assertJsonPath("filename", "spec.txt")
   .assertJsonPath("size", 11);
```
