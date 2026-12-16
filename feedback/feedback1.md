# Feedback #1 — Security hardening audit (lyn-java v0.1.0)

Date: 2026-12-16 · Scope: `src/main/java/dev/lyn/**`, `runtime/*.js`, `bin/lynj` · Baseline: all 15 test groups (85 assertions) passed before any change.

Findings were recorded before any fix. Each finding has an ID, a severity, where it is, a concrete attack, and the fix applied. The status column in the summary records the outcome after the fix pass.

## Summary

| ID | Severity | Finding | Status |
|----|----------|---------|--------|
| SEC-01 | Critical | Lyn Studio is unauthenticated, on by default, and stays on in production (`--prod`, `LYN_ENV=production`) | Fixed |
| SEC-02 | High | `private`/`protected` helper methods in `.lynj` files are emitted `public` and exposed as RPCs | Fixed |
| SEC-03 | High | `@Auth` on page components is parsed but never enforced | Fixed |
| SEC-04 | High | Endpoints ignore the `@Auth("ability")` checker and `@RateLimit` | Fixed |
| SEC-05 | High | CSRF: `/_lyn/rpc` and `@Route` endpoints accept cross-site requests (JSON parsed regardless of content type, no custom header or Fetch-Metadata check) | Fixed |
| SEC-06 | High | Hard-coded fallback HMAC session secret is used silently in production | Fixed |
| SEC-07 | High | Unbounded request bodies and no request read timeout (memory exhaustion, slowloris) | Fixed |
| SEC-08 | Medium | SQLite CLI driver interpolates values into SQL text; error messages echo bound values | Fixed |
| SEC-09 | Medium | Live hub: an empty channel list returns every channel's events; no per-user channel authorization; unbounded channel list; a bad cursor gives a 500 | Fixed |
| SEC-10 | Medium | XSS through `javascript:` URLs in `href`/`src`/`action`/… (SSR and client `applyAttr`); attribute names not validated | Fixed |
| SEC-11 | Medium | Island state JSON and inline component JS escaping is incomplete (`<!--`, `</SCRIPT>` case variants, U+2028/2029) | Fixed |
| SEC-12 | Medium | SMTP header/command injection (CRLF in to/from/subject); no dot-stuffing (SMTP smuggling); no socket timeouts | Fixed |
| SEC-13 | Medium | Response header CRLF injection via `Page.header`, `Page.redirect` and custom response headers | Fixed |
| SEC-14 | Medium | Batch RPC returns raw exception messages in production | Fixed |
| SEC-15 | Low | No baseline security headers (`nosniff`, framing, referrer policy) | Fixed |
| SEC-16 | Low | Static files: dotfiles served, symlinks followed outside `public/`, `publicDir` not normalized in the explicit `LynConfig` constructor | Fixed |
| SEC-17 | Low | `/_lyn/health` discloses the exact Java and framework versions in production | Fixed |
| SEC-18 | Low | Upload `filename` is unsanitized (path traversal when used to build paths); multipart regexes recompiled per part | Fixed |
| SEC-19 | Low | RPC rate-limiter map grows without bound (one entry per function and IP, forever) | Fixed |
| SEC-20 | Low | Service-to-service HMAC signature has no timestamp, so requests can be replayed | Fixed (opt-in V2 verify) |
| SEC-21 | Low | PBKDF2 default of 100k iterations is below OWASP guidance (600k); verify accepts any iteration count | Fixed |
| SEC-22 | Low | `Page.meta`, `lyn-*` meta tags and `LynProject.escHtml` escape only some characters | Fixed |
| SEC-23 | Low (availability) | `DevServer.stop()` leaves non-daemon worker threads running, so the JVM never exits | Fixed |
| SEC-24 | Info | `Page.redirect(userInput)` allows open redirects | Documented + `Page.redirectLocal` helper |
| SEC-25 | Info | `style={map}` values are not CSS-sanitized (CSS injection, no script) | Documented |
| SEC-26 | Info | Rate limits key on the socket address; behind a reverse proxy all users share one bucket | Documented |

---

## Details

### SEC-01 — Critical — Unauthenticated Studio in every environment
**Where:** `LynConfig` (`studio = true` default), `LynApp.dispatch`, `LynStudio.handle`, `LynCli.cmdServe` (`--prod` keeps `cfg.studio`).
**Problem:** `/_lyn/studio/**` has no authentication and is served whenever `studio` is true, which is the default. `LYN_ENV=production` and `lynj serve --prod` turn off `dev` but not `studio`. Anyone who can reach the port can:
- read every route, RPC name and parameter list, file path, absolute project root, Java version and the `LYN_*`/`SPRING_*`/`JAVA*` environment (the redaction is name-based, so e.g. `SPRING_DATASOURCE_URL=postgres://user:pass@…` is shown);
- read live-hub payloads, queue job payloads and errors, and request paths from the profiler;
- `POST /_lyn/studio/api/live/notify` to forge realtime events that every connected browser receives (no CSRF protection either: the `X-Lyn-Studio` header the UI sends is never checked);
- use the RPC Playground to call every server function.

**Fix:** Studio is served only when `dev && studio`. It answers only loopback clients unless `"studio_remote": true` is set in `lyn.json`. State-changing Studio `POST`s require the `X-Lyn-Studio: 1` header and are refused for cross-site Fetch-Metadata. `--prod` turns Studio off explicitly. Otherwise the request gets the normal 404.

### SEC-02 — High — Private helpers exposed as RPC
**Where:** `Analyzer.analyze` (all lowercase top-level methods become `FnDef`), `JavaEmitter.emitFunction` (always `public`), `LynProject.rebuild` (registers every `FnDef` in `ServerRegistry`).
**Problem:** `private Map<String,Object> chargeCard(String userId, int cents)` in a `.lynj` file can be called by anyone with `POST /_lyn/rpc {"fn":"chargeCard","args":["victim",100000]}`. The `private` modifier is silently dropped.
**Fix:** The analyzer records `private`/`protected`. Such functions are still emitted (callable from server code) but are not registered as RPCs. Calling one from browser event-handler code is now a compile error that names the function.

### SEC-03 — High — `@Auth` on pages not enforced
**Where:** `Analyzer` stores `CompDef.auth`; `LynProject`/`LynApp` never check it when rendering.
**Problem:** `@Auth("admin") @Route("/admin") public LynNode AdminPage()` renders for anonymous users.
**Fix:** `LynApp` checks the page component's `@Auth` through the same checker as RPCs before rendering. An anonymous user gets a redirect to `login_path` (if configured, with `?next=`) or 401; an authenticated user without the ability gets 403.

### SEC-04 — High — Endpoint `@Auth(ability)` and `@RateLimit` ignored
**Where:** `LynApp.handleEndpoint` only checks `req.user == null`.
**Problem:** Any logged-in user passes `@Auth("admin")` on an endpoint, and `@RateLimit` on an endpoint does nothing.
**Fix:** `ServerRegistry` now exposes `checkAuth(AuthAnn, user)` and `checkRateLimit(key, RateLimitAnn, ip)`. Endpoints and RPCs share them.

### SEC-05 — High — CSRF on RPC and endpoints
**Where:** `LynApp.handleRpc` (`req.jsonMap()` parses the body whatever the `Content-Type`), `handleEndpoint`.
**Problem:** With cookie sessions (`LynApp.sessionMiddleware`), a cross-site page can submit `<form enctype="text/plain" method=POST action="https://app/_lyn/rpc">` whose body is valid JSON (`{"fn":"deleteAccount","args":[],"x":"="}`). This needs no preflight, and the call runs as the victim.
**Fix:** RPC requires the `X-Lyn-Rpc: 1` header, which the browser runtime, Studio and `LynService` already send. A custom header forces a CORS preflight, which Lyn never approves. RPC and non-GET/HEAD/OPTIONS endpoints are also refused (403) when the browser reports `Sec-Fetch-Site: cross-site`. `"csrf": false` in `lyn.json` turns this off for apps that do their own CSRF handling.

### SEC-06 — High — Fallback session secret in production
**Where:** `LynAuth.secret()` falls back to `"lyn-dev-secret-change-in-production"`.
**Problem:** If `LYN_APP_SECRET` is missing in production, anyone can forge a session cookie such as `{"id":1,"role":"admin"}`. The secret is also read only from the process environment, not from `.env` files loaded by `LynEnv`.
**Fix:** The secret is resolved via `LynEnv` (so `.env` works). With `LYN_ENV=production` and no secret, `secret()` throws `IllegalStateException`. In dev a one-time warning is printed. Secrets shorter than 32 bytes produce a one-time warning.

### SEC-07 — High — Unbounded bodies and no read timeout
**Where:** `DevServer.handleExchange` and `ServletAdapter.dispatch` (`Java8.readAllBytes` with no cap); multipart parsing copies the body several times.
**Problem:** One multi-gigabyte POST exhausts the heap. Slow clients hold worker threads indefinitely.
**Fix:** `maxBodyBytes` (default 10 MiB, `max_body_bytes` in `lyn.json`) is enforced from `Content-Length` and while streaming; over the limit the response is 413. `DevServer` sets `sun.net.httpserver.maxReqTime=30` seconds unless the operator already set it. RPC batches are capped at 50 calls and live channel lists at 50 channels.

### SEC-08 — Medium — SQLite CLI value interpolation
**Where:** `LynDb.Conn.quoteVal`, `interpolate`, `runSqliteCli`.
**Problem:** The zero-dependency SQLite path builds SQL text and pipes it to `sqlite3`. `'`-doubling is correct for normal strings, but:
- any `Number` subclass is emitted via `toString()` (a custom `Number` or `BigDecimal` with an exotic `toString` lands in SQL verbatim; `NaN`/`Infinity` become identifiers);
- control characters (NUL, CR, LF) in values go through the CLI's line reader, which is not a SQL tokenizer;
- failures throw `"SQLite error: … (SQL: <fully interpolated SQL>)"`, so passwords, tokens or PII in bound values reach logs and, in dev, HTTP responses;
- a database path beginning with `-` is parsed as a CLI option.

**Fix:** Integers are emitted via `toString`; floating-point values only when finite (`NULL` otherwise); any other `Number` is quoted as a string. Strings containing control characters are emitted as `CAST(X'<utf8-hex>' AS TEXT)`, and `byte[]` as `X'…'`. Error messages carry only the parameterized SQL template. `sqlite3` runs with `-bail` and, when supported (probed once), `-safe`, which blocks `ATTACH`, `load_extension`, `readfile`/`writefile` and shell dot-commands. Paths that start with `-` are prefixed with `./`.

### SEC-09 — Medium — Live hub authorization gaps
**Where:** `LynApp.handleLive`, `LiveHub.since`, `LiveHub.isAllowed`.
**Problem:** `GET /_lyn/live` with no `channels` returns events from every channel (including `user:42`-style private channels), even when an allowlist is configured. There is no hook to authorize a channel for a particular user. `cursor=abc` gives a 500.
**Fix:** An empty channel list returns no events (cursor only). `LiveHub.authorize((channel, user) -> boolean)` adds a per-user check (403 when it refuses). The channel count per request is capped at 50, and a malformed cursor gives 400.

### SEC-10 — Medium — Dangerous URL schemes and attribute names
**Where:** `LynBase._renderAttr` (SSR) and `runtime/lyn.js` `applyAttr` (client updates).
**Problem:** `<a href={user.website}>` with `javascript:alert(document.cookie)` is stored XSS. Attribute names were not validated (defense in depth if names ever come from data).
**Fix:** URL-bearing attributes (`href`, `src`, `action`, `formaction`, `xlink:href`, `poster`, `cite`, `background`, `data`, `ping`, `manifest`, `codebase`) with `javascript:`, `vbscript:` or non-image `data:` schemes (whitespace/control-character obfuscation included) are replaced with `about:invalid#lyn-blocked`, on both server and client. Invalid attribute names are dropped.

### SEC-11 — Medium — Script-context escaping
**Where:** `ComponentContext.renderStateScripts` (only `</` escaped); `BrowserRuntime.runtimeTags` (`</script>` and `</SCRIPT>` only).
**Problem:** State containing `<!--<script>` puts the HTML parser in "script data double escaped" state, so the closing tag is swallowed and the rest of the page becomes script text (a markup-injection primitive). `</Script>` in component JS strings bypasses the case-sensitive replacement.
**Fix:** State JSON escapes `<`, `>`, `&`, U+2028 and U+2029 as `\uXXXX`. Inline component JS uses case-insensitive `</script` → `<\/script` and `<!--` → `<\!--` replacement.

### SEC-12 — Medium — SMTP injection and smuggling
**Where:** `LynMail.SmtpDriver.deliver`.
**Problem:** A user-supplied `to` such as `a@x.com>\r\nRCPT TO:<victim@y.com` injects SMTP commands. A subject with `\r\nBcc: …` injects headers. A body line containing only `.` ends DATA early, and the rest is sent as a new SMTP transaction (SMTP smuggling). The socket has no timeouts.
**Fix:** CR, LF and NUL in `to`, `from` and `subject` are rejected (`IllegalArgumentException`); addresses with `<`/`>` are rejected. Body line endings are normalized to CRLF and dot-stuffed (RFC 5321 §4.5.2). Non-ASCII subjects are RFC 2047-encoded. Connect timeout is 10 s and read timeout 30 s. Redis gets the same connect timeout.

### SEC-13 — Medium — Response header injection
**Where:** `Page.header`, `Page.redirect`, `LynResponse.headers` written by `DevServer` and `ServletAdapter`.
**Problem:** On Java 8's `HttpServer` (and some servlet containers), a header value containing CRLF splits the response, enabling cache poisoning or `Set-Cookie` injection. `Page.redirect(req.query("next"))` is the typical sink.
**Fix:** `LynApp.handle` sanitizes every response header once, after all middleware: names that are not RFC 7230 tokens are dropped, and CR/LF/NUL are stripped from values.

### SEC-14 — Medium — Error detail leak in batch RPC
**Where:** `LynApp.handleRpc` batch branch: `String.valueOf(err.getMessage())`.
**Problem:** In production, single RPC errors are masked but batch errors are not (SQL text, file paths and internal state leak).
**Fix:** Batch errors use the same policy as `handleError`: `HttpError`/`ValidationError` messages (and validation `errors`) are passed through; everything else is "Internal server error" outside dev.

### SEC-15 — Low — Missing default security headers
**Fix:** Unless the app or middleware already set them: `X-Content-Type-Options: nosniff`, `X-Frame-Options: SAMEORIGIN`, `Referrer-Policy: strict-origin-when-cross-origin`. (No default CSP: islands use inline JSON/JS. That is a separate design item.)

### SEC-16 — Low — Static file serving
**Fix:** `publicDir` and the other directories are normalized to absolute paths in both constructors. Path segments starting with `.` are refused (except `/.well-known/`). The resolved real path must stay inside the real `publicDir`, so symlinks out of `public/` are refused.

### SEC-17 — Low — Health endpoint fingerprinting
**Fix:** Outside dev, `/_lyn/health` returns only `ok`, `framework` and `hash`.

### SEC-18 — Low — Upload filenames
**Fix:** Added `UploadedFile.safeFilename()` (basename only; strips control characters, path separators and leading dots; limited to 200 chars; never empty) and `UploadedFile.saveInto(dir)`, which uses it and verifies the result stays in `dir`. `filename` keeps the raw client value for display. Multipart regexes are precompiled, and the part count is capped at 1000.

### SEC-19 — Low — Rate-limit map growth
**Fix:** When the map passes 10,000 keys, idle and expired buckets are pruned.

### SEC-20 — Low — Replayable service calls
**Fix:** `LynService.call` now also sends `X-Lyn-Service-Ts` and `X-Lyn-Service-Sig-V2 = HMAC(ts + "." + body)`. The new `LynService.verifyRequest(req, secret, maxSkewSeconds)` checks V2 and the timestamp window. The legacy `X-Lyn-Service-Sig` (body-only) is still sent, and `verifySignature` is unchanged, so other Lyn ports keep working.

### SEC-21 — Low — Password hashing parameters
**Fix:** The default is 600,000 iterations (OWASP 2023, PBKDF2-HMAC-SHA256). Existing hashes still verify because the iteration count is stored in the hash. `verifyPassword` refuses counts outside 1,000–10,000,000, and `LynAuth.needsRehash(stored)` was added.

### SEC-22 — Low — Incomplete escaping helpers
**Fix:** `Page.meta` and the injected `lyn-rpc`/`lyn-layouts` meta tags use full attribute escaping. `LynProject.escHtml` also escapes `'`.

### SEC-23 — Low (availability) — Server threads never stop
**Problem:** `DevServer` creates a fixed pool of non-daemon threads and `stop()` never shuts it down. Any process that embeds and stops the server (including the test suite) never exits. More than 10 hung test JVMs from earlier runs were observed on this machine.
**Fix:** `stop()` shuts down the executor. Worker threads are daemon threads with descriptive names.

### SEC-24 / 25 / 26 — Informational
- **Open redirect:** `Page.redirect(url)` stays as is (developers redirect off-site on purpose). Added `Page.redirectLocal(url)`, which accepts only same-origin paths (`/x`, not `//evil` or `/\evil`) and falls back to `/`.
- **CSS injection:** `style={map}` values are developer data. A value containing `;` can add declarations but cannot run script after attribute escaping. Validate untrusted values before putting them in styles.
- **Proxies:** `X-Forwarded-For` is deliberately not trusted. Behind a reverse proxy, construct `LynRequest` with the real client IP in your adapter or middleware.

## Verification

- Suite before: 15 groups / 85 assertions passed. Suite after: **16 groups / 123 assertions passed** on JDK 17.0.19 and JDK 27.0.1. Sources also compile with `javac --release 8`.
- Intentional behavior changes in existing tests: `LynAppTester.rpc()`/`rpcBatch()` now send `X-Lyn-Rpc: 1` (like the browser runtime), and the Studio `POST` tests use the new `LynAppTester.studioPost()` (adds `X-Lyn-Studio: 1`).
- The new group "Security hardening (feedback #1)" covers SEC-01 through SEC-18 and SEC-20 to SEC-24, including a live TCP 413 check, a fake SMTP server that checks dot-stuffing on the wire, a real `sqlite3` round trip of injection strings, and a check that the `DevServer` worker threads end after `stop()`. SEC-19 (rate-limit pruning) has no dedicated test; it only runs once more than 10,000 keys exist.
- `runtime/dist` was rebuilt with `node runtime/build.mjs`. Only `lyn.js` and `manifest.json` changed.

## Behavior changes for app authors

1. Non-browser RPC clients must send `X-Lyn-Rpc: 1` (`LynService` already does). To opt out, set `"csrf": false`.
2. `private`/`protected` top-level methods in `.lynj` files are no longer RPCs.
3. `@Auth` on page components and `@Auth("ability")`/`@RateLimit` on `@Route` endpoints are now enforced.
4. Studio: dev only, loopback only (`"studio_remote": true` to widen), and `X-Lyn-Studio` required on its `POST`s.
5. `LYN_ENV=production` without `LYN_APP_SECRET` fails when signing or verifying sessions.
6. Request bodies over 10 MiB get `413` (`max_body_bytes`).
7. `GET /_lyn/live` without `channels` returns no events.
8. `LynMail.deliver` throws `IllegalArgumentException` for addresses or subjects with line breaks or malformed addresses.

## Follow-ups (not done here)

- A default Content-Security-Policy needs nonce support for the inline island scripts (`BrowserRuntime.runtimeTags`). The SPA `nav.js` already reads a runtime `nonce`.
- Bounded request header size/count on JDK 8 `HttpServer` (newer JDKs enforce `sun.net.httpserver.maxReqHeaders`).
- An optional trusted-proxy setting so rate limits can use `X-Forwarded-For` safely behind a known proxy.
