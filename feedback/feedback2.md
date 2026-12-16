# Feedback #2: second security hardening audit (lyn-java v0.1.0)

Date: 2026-12-16 · Branch: `security-hardening-2` (on top of `security-hardening-1`, which fixed feedback #1, SEC-01 to SEC-26) · Scope: `src/main/java/dev/lyn/**`, `runtime/*.js`, `bin/lynj`, docs · Baseline: 16 test groups, 123 assertions, all passing.

This is a second pass over the code after the feedback #1 fixes. It looks for what the first pass missed, and for gaps in the first pass's own fixes. Findings were recorded here before any fix.

The evidence comes from two probes:
- [`probes/Probe2.java`](probes/Probe2.java) drives `LynApp` in memory.
- [`probes/navigate.cjs`](probes/navigate.cjs) loads `runtime/lyn.js` in Node.

Each prints `[VULNERABLE]` or `[ok]` per check. All 19 checks printed `[VULNERABLE]` before the fixes, and all print `[ok]` after them.

**Status:** all 16 findings are fixed and tested. See "Verification" and "Behavior changes for app authors" at the end.

## Summary

| ID | Severity | Finding | Status |
|----|----------|---------|--------|
| R2-01 | High | Studio's loopback check is bypassed by DNS rebinding and by a reverse proxy on the same host | Fixed |
| R2-02 | High | The built-in development session secret is used whenever `LYN_ENV` isn't `production`, including `lynj serve --prod` and Spring/Servlet deployments | Fixed |
| R2-03 | High | Mass assignment: `Model.create`/`updateById` write any column the client sends; identifier stripping turns `is_admin;--` into `is_admin` | Fixed |
| R2-04 | Medium | Queue progress and results are public over `/_lyn/live`: the `jobs` channel lists every job id, and `job:<id>` shows its result | Fixed |
| R2-05 | Medium | Lowercase `on*` and `srcdoc` attributes with expression values render data as script (SSR and client), and the compiler accepts them | Fixed |
| R2-06 | Medium | `lyn.navigate()`, and so the reactive `Page.redirect`, follow `javascript:` and `data:` URLs (DOM XSS) | Fixed |
| R2-07 | Medium | Service mesh: `--split` workers accept unsigned calls unless the app adds middleware; signed calls can be replayed within the window | Fixed |
| R2-08 | Low | Endpoint CSRF protection relies on `Sec-Fetch-Site` alone; with no such header, a cross-site `Origin` is not checked | Fixed |
| R2-09 | Low | RPC/endpoint arguments: bad types give 500, out-of-range integers wrap silently, some primitive types crash | Fixed |
| R2-10 | Low | JSON parser: no nesting limit (`StackOverflowError`), and trailing data is accepted | Fixed |
| R2-11 | Low | Uploads trust the client's content type; `safeFilename()` keeps `.html`/`.svg`; static SVGs can run script | Fixed |
| R2-12 | Low | Studio env redaction misses URL-, `PASS`- and `PWD`-shaped secrets | Fixed |
| R2-13 | Low | Session tokens without `_exp` never expire; no cookie helper sets `HttpOnly`/`Secure`/`SameSite` | Fixed |
| R2-14 | Low | `LynStorage.LocalDisk` follows symlinks inside its root, so writes can land outside it | Fixed |
| R2-15 | Low | `LynMail.SmtpDriver` can only talk plaintext SMTP: no TLS, no AUTH | Fixed |
| R2-16 | Low | Unexpected server errors are hidden from clients in production but never logged either | Fixed |

---

## Details

### R2-01: High: Studio's loopback check is bypassable
**Where:** `LynApp.studioAllowed` (`isLoopback(req.remoteAddr)` only).
**Problem:** Feedback #1 limited Studio to dev mode and loopback clients. Dev mode is still the default (`lyn.json` without `"dev": false`, `lynj serve` without `--prod`, `LynApp.fromDir` in an embedding app), and a loopback socket address doesn't mean a local user. There are two ways around it:
- **DNS rebinding.** A developer visits `http://attacker.example:8084/`, whose DNS then answers `127.0.0.1`. The attacker's page is now same-origin with the dev server, so `Sec-Fetch-Site` is `same-origin` and it can send `X-Lyn-Studio: 1`. It reads the environment, routes, queue and live payloads, forges live events, and calls every RPC through Studio's playground.
- **A reverse proxy on the same host** (nginx, Caddy, `kubectl port-forward`, an SSH tunnel). Every request arrives from `127.0.0.1`, so Studio is served to the internet.

**Probe:** `studio-dns-rebinding`: `Host: attacker.example` from 127.0.0.1 gets 200. `studio-behind-proxy`: `X-Forwarded-For: 203.0.113.9` from 127.0.0.1 gets 200.
**Fix:** Unless `studio_remote` is set, Studio also requires:
- a `Host` of `localhost`, `*.localhost`, `127.x.x.x`, `[::1]`, or a name listed in the new `studio_hosts` setting;
- no proxy headers (`Forwarded`, `X-Forwarded-For`, `X-Forwarded-Host`, `X-Real-IP`).

A request that fails either check gets the normal 404.

### R2-02: High: Known development secret outside `LYN_ENV=production`
**Where:** `LynAuth.secret()` falls back to the constant `"lyn-dev-secret-change-in-production"` unless `LYN_ENV=production`. `lynj serve --prod` does not set `LYN_ENV`.
**Problem:** Feedback #1 made a missing secret fatal only when `LYN_ENV=production`. Many deployments never set that variable: `lynj serve --prod`, a Spring Boot app embedding `LynApp`, a container started with `APP_ENV`. They all sign sessions with a key published in the source, so anyone can mint `{"id":1,"role":"admin"}`.
**Probe:** `forged-session-dev-secret`: a token signed with the literal string decodes to an admin session.
**Fix:** There is no built-in secret any more. Without a configured secret:
- production throws;
- `lynj serve --prod` counts as production (it now marks the process as production);
- everywhere else, a random per-process secret is generated with a one-time warning. Sessions then don't survive a restart, which is the correct trade for an unconfigured app.

`LYN_ENV`/`APP_ENV` values `production` and `prod` both count.

### R2-03: High: Mass assignment in `LynDb.Model`
**Where:** `LynDb.Model.create`, `updateById`, `Query.insert`/`update`, `Conn.quoteIdent`.
**Problem:** `Task.create(data)` with `data` straight from an RPC argument (`Map<String,Object>`) writes every key as a column: `role`, `is_admin`, `owner_id`, `balance`. `quoteIdent` silently deletes characters outside `[A-Za-z0-9_]`, so a deny-list on the exact name is also bypassed (`"is_admin;--"` becomes `"is_admin"`).
**Probe:** `mass-assignment`: `create({"name":"eve","is_admin;--":1})` stores `is_admin=1`.
**Fix:** `Model` gets `fillable(...)` and `guarded(...)` and is closed by default: `create`/`updateById` throw unless the model declares `fillable` (an allow-list) or explicitly opts out with `guarded()` (empty, meaning everything is allowed). Keys are checked as written: a key that isn't a plain identifier, is guarded or isn't fillable is refused. Lyn PHP and lyn-python made the same decision, closed by default. `quoteIdent` throws on characters it used to strip, so `Query` can no longer write to a column under a different name than the caller wrote. The query builder itself (`LynDb.table(...)`) stays a developer API and is unchanged apart from that.

### R2-04: Medium: Queue progress readable by anyone
**Where:** `LynQueue.Manager.publish` (`LiveHub.global().notify("jobs", summary)` and `notify("job:" + id, progress)`), `LiveHub` (`allowAll = true` by default), job ids `job_` plus 12 hex characters.
**Problem:** Any visitor can `GET /_lyn/live?channels=jobs` and get every job's id, name and status. With an id, `channels=job:<id>` returns the job's full progress record, including `result` and `error`: report URLs, generated tokens, exception text. The ids are only 48 bits, and they are listed anyway.
**Probe:** `queue-live-leak`: an anonymous client reads a private download URL from another user's export job.
**Fix:**
- `jobs` is now a reserved channel. `/_lyn/live` refuses it unless the app explicitly lists it in `allow("jobs")` (then `authorize(...)` still applies).
- Job ids are 128-bit random (`job_` plus 32 hex characters), so `job:<id>` is a capability URL that only the dispatcher knows.
- The docs show `authorize` for `job:*` when ids are shared.

### R2-05: Medium: `on*` / `srcdoc` attributes with data
**Where:** the compiler (`JavaEmitter`, `JavaToJs`: only `on[A-Z]…` is treated as an event), `LynBase._renderAttr`, `runtime/lyn.js` `applyAttr`.
**Problem:** `<a onclick={user.bio}>` compiles to a plain attribute, so the user's data becomes inline script (SSR `onclick="alert(document.domain)"`, and the same after client updates). `<iframe srcdoc={comment}>` puts user HTML into a same-origin iframe. Feedback #1 blocked script URLs but not these two attribute families.
**Probe:** `onclick-expression-attr`, `srcdoc-expression-attr`, `onclick-compiles`.
**Fix:**
- An expression value on an attribute whose lowercase name starts with `on` (other than the `onX` camelCase event props) is a compile error.
- At render time, the server and the client drop such attributes and `srcdoc` when their value is dynamic.
- A literal `srcdoc="..."` written in the source still works.

> **As built:** both forms (`onclick={…}` and `srcdoc={…}`) are compile errors that name the component and suggest the camelCase prop. `LynBase._renderAttr` drops them on the server. In the browser, `applyAttr` refuses computed `on*`/`srcdoc` values (reported via `lyn:error`) unless the value comes from a literal in a component template (`blocks.js` passes `trusted` for static templates). One edge case: a *literal* lowercase `onclick="…"` written inside a part the browser renders as a virtual-DOM block is no longer applied there. Use `onClick={…}`.

### R2-06: Medium: `navigate()` follows script URLs
**Where:** `runtime/lyn.js` `lyn.navigate`, `runtime/nav.js` `navigate`; reached by `Page.redirect(...)` in a reactive component and by app code.
**Problem:** `new URL("javascript:alert(1)")` is a valid URL with a different origin, so `navigate` passes it to `location.assign`, which runs it. A component that does `Page.redirect(state.next)` with `next` taken from the query string is a DOM XSS.
**Probe:** `navigate.cjs`: `javascript:`, mixed-case `JaVaScRiPt:` and `data:text/html` are all followed.
**Fix:** `navigate` accepts only `http:` and `https:` URLs. Anything else is reported to the console and ignored.

### R2-07: Medium: Service-mesh calls unverified by default and replayable
**Where:** `LynApp` (no signature check), `LynService.verifyRequest` (opt-in middleware), `LynService.register` (reads `LYN_SERVICE_SECRET` from the process env only, not `.env`).
**Problem:** The documented `--split` setup starts the worker with plain `lynj serve ./services/billing`. That worker runs any RPC for any caller, because verification only happens if the app author adds the middleware from the docs. With the middleware, a captured V2 request can be replayed as often as the attacker likes within the 300 s window.
**Probe:** `service-replay`: the same signed request verifies twice.
**Fix:**
- `lynj serve --service` (or `"service_only": true` in `lyn.json`) makes the node require a valid V2 signature on every RPC. The secret is `LYN_SERVICE_SECRET` (env or `.env`); the node refuses to start without one.
- Any node that has a service secret also checks a signature whenever one is sent, so a bad signature gets 401.
- `verifyRequest` remembers signatures it accepted until they expire, so a replay gets 401.
- `register` reads the secret through `LynEnv`.

> **As built:** a request that carries only the legacy `X-Lyn-Service-Sig` (other Lyn ports) is checked against the body with `verifySignature`, because a legacy signature can't carry replay protection. A service-only node requires V2. `verifyRequest` caches its result on the request (`LynRequest.serviceVerified`), so the documented middleware and the built-in check can both run without the second one mistaking the request for a replay.

### R2-08: Low: Endpoint CSRF without Fetch Metadata
**Where:** `LynApp.isCrossSite`.
**Problem:** Unsafe `@Route` endpoints refuse only requests marked `Sec-Fetch-Site: cross-site`. Browsers without Fetch Metadata (Safari before 16.4, older embedded web views, some privacy proxies that strip it) send only `Origin`, and a cross-site form POST then goes through.
**Probe:** `endpoint-csrf-origin-only`: `Origin: https://evil.example` with `Host: app.example.com` gets 200.
**Fix:** When `Sec-Fetch-Site` is absent, an `Origin` that doesn't match the request's host (or `X-Forwarded-Host`), or the literal `null`, counts as cross-site.

### R2-09: Low: Argument coercion
**Where:** `ServerRegistry.coerce`, `invoke`, `LynApp.handleEndpoint`.
**Problem:**
- `echoInt("abc")` gives a 500 (`NumberFormatException`) instead of a client error.
- `4294967297` becomes `1` (`Number.intValue()` wraps), which can turn an out-of-range id or amount into a different, valid one.
- `float`, `short`, `byte` and `char` parameters crash on `null`.
- A JSON object sent to a `String` parameter becomes its `toString()`.

**Probe:** `rpc-bad-arg-500`, `rpc-int-overflow`.
**Fix:** Coercion is strict and range-checked: integers must be whole and in range, and decimals finite. Every primitive type is supported. Collections and maps must match the declared type. A failure is a 400 that names the parameter, and extra arguments beyond the declared ones get a 400 as well.

### R2-10: Low: JSON parser limits
**Where:** `LynJson.Parser`.
**Problem:** Nested arrays recurse without a limit. 200,000 `[` characters overflow the stack (`StackOverflowError` escapes the `catch (Exception)` in `LynRequest.json`, so the client gets a 500, and the overflow can hit inside other code's `finally` blocks). The parser also ignores anything after the first value, so `{"fn":"x"} trailing` is accepted, which makes content smuggling between parsers easier.
**Probe:** `json-depth`, `json-trailing-garbage`.
**Fix:** The nesting depth is capped at 256. Trailing non-whitespace is an error. A malformed `\u` escape is a parse error, not an index exception.

### R2-11: Low: Upload type trust
**Where:** `UploadedFile`, static serving.
**Problem:** `contentType` is whatever the client declared, and `safeFilename()` keeps `.html`, `.svg` or `.xhtml`. An app that saves an "avatar" under `public/` with its client name serves attacker HTML or SVG from its own origin. SVG files from `public/` are served as `image/svg+xml` with no script restriction.
**Probe:** `upload-type-trusted`.
**Fix:**
- `UploadedFile.detectedType()` sniffs magic bytes (PNG, JPEG, GIF, WebP, PDF, ZIP, MP4, and HTML/SVG markup).
- `safeName()` returns a random name with an extension that matches the detected type.
- `validate(maxBytes, allowedTypes...)` checks the declared and detected types. A declared image whose bytes aren't one is refused, and HTML/SVG/XML must be allowed by exact name.
- Static `.svg` responses get `Content-Security-Policy: default-src 'none'; style-src 'unsafe-inline'; img-src data:; sandbox`.

> **As built:** `safeFilename()` is unchanged (it is for display names and keeps the client's extension). Code that stores files should use `safeName()`, and the uploads docs now do.

### R2-12: Low: Studio env redaction
**Where:** `LynStudio.SECRET_RE`.
**Problem:** Feedback #1 cites `SPRING_DATASOURCE_URL=postgres://user:pass@…` as an example, but the redaction still only matches `DATABASE_URL`. `*_PASS`, `*_PWD`, `*_URL`/`*_URI` with credentials and `*_SALT` are shown in full.
**Probe:** `studio-env-redaction`.
**Fix:** The name pattern is wider (`PASS`, `PWD`, `SALT`, `SIGN`, `COOKIE`, `SESSION`, `CERT`). Any value that contains URL credentials (`scheme://user:pass@`) has them masked, whatever the name.

### R2-13: Low: Session token lifetime and cookie flags
**Where:** `LynAuth.decodeSession`; the docs show `encodeSession` but never how to set the cookie.
**Problem:** A token without `_exp` (for example, one minted by other code with the same key) never expires. Apps hand-roll `Set-Cookie` and usually forget `HttpOnly`, `Secure` and `SameSite`.
**Probe:** `session-without-exp`.
**Fix:**
- `decodeSession` requires a numeric `_exp`.
- New `LynAuth.sessionCookie(name, token, maxAgeSeconds, secure)` returns a `Set-Cookie` value with `Path=/; HttpOnly; SameSite=Lax` and `Secure` when asked, and `clearSessionCookie(name)` returns one that expires it.
- The docs use them.

### R2-14: Low: Storage symlinks
**Where:** `LynStorage.LocalDisk.safePath`.
**Problem:** The lexical `startsWith(root)` check passes for `link/x` when `root/link` is a symlink to another directory. Anything that can create a symlink in the storage root (an unpacked archive, a shared volume) turns uploads into writes elsewhere.
**Probe:** `storage-symlink-escape`.
**Fix:** `safePath` resolves the deepest existing ancestor with `toRealPath()` and requires it to stay inside the real root. Writes do not follow a symlink at the final path either.

### R2-15: Low: SMTP without TLS or AUTH
**Where:** `LynMail.SmtpDriver`.
**Problem:** The driver speaks only plaintext SMTP with no authentication. Every hosted mail provider needs AUTH, so in practice the alternatives are an open relay or hand-written code. Mail content (password reset links) crosses the network in clear.
**Fix:**
- `SmtpDriver.startTls()` and `SmtpDriver.implicitTls()` use the JDK's default trust store with hostname verification. With `startTls()`, a server that doesn't offer STARTTLS is an error, never a silent downgrade.
- `auth(user, password)` sends `AUTH PLAIN` only over TLS, or to a loopback host.

### R2-16: Low: Unlogged server errors
**Where:** `LynApp.handleError`, batch RPC errors.
**Problem:** Outside dev, an unexpected exception becomes `Internal server error` and is not written anywhere. Probing, injection attempts and real failures leave no trace for the operator.
**Fix:** Unexpected errors are logged to stderr with a short random reference: method, path and stack trace, but not the request body. The client gets the same reference (`"ref": "…"`) so a user report can be matched to a log line. This applies to single RPCs, batch RPC entries, endpoints and HTML 500 pages (`Internal server error (ref …)`).

---

## Not changed (by design, or out of scope)

- **`LiveHub` allows every channel by default.** That is the documented model. Apps that publish private data use `allow(...)` and `authorize(...)`. Only the framework's own `jobs` channel is now reserved (R2-04).
- **`html={...}`** is the documented trusted-HTML attribute (`innerHTML`). It stays trusted.
- **`Sec-Fetch-Site: same-site`** (sibling subdomains) is still allowed for endpoints, as many apps split `app.` and `api.` hosts. RPC is not affected: the `X-Lyn-Rpc` header already forces a CORS preflight.
- **Redis AUTH over plaintext** (`LynCache`): Redis is normally on a private network. TLS for Redis is a feature request, not a fix.

## Verification

- **Suite.** Before: 16 groups, 123 assertions. After: **17 groups, 175 assertions, all passing**:
  - on JDK 17.0.19;
  - on JDK 27.0.1, with the main sources compiled `--release 8`.

  The new group "Security hardening (feedback #2)" covers every finding:
  - Studio Host/proxy rules and `studio_hosts`;
  - the random dev secret, and production with `APP_ENV=prod`;
  - mass assignment on a real `sqlite3` database (including `IS_ADMIN`, `is_admin;--` and ` is_admin`);
  - the reserved `jobs` channel and 128-bit ids;
  - compile errors and the SSR drop for `on*`/`srcdoc`;
  - mesh signing on a service node (unsigned 401, signed 200, replay 401, legacy signature good and bad);
  - the Origin CSRF fallback;
  - strict coercion for every primitive;
  - JSON depth and trailing data;
  - upload sniffing and `validate`, and the SVG CSP;
  - storage symlinks;
  - STARTTLS without a downgrade, and AUTH PLAIN, against a fake SMTP server;
  - error references.
- **Node.** The new [`test/node_security_test.mjs`](../test/node_security_test.mjs) checks `navigate()` and `applyAttr` in the shipped `runtime/dist/lyn.js`. The suite runs it, and it also passes against the unminified `runtime/lyn.js`. The existing Node hydration and drag-and-drop E2E still passes with the rebuilt runtime.
- **Runtime build.** `runtime/dist` was rebuilt with `node runtime/build.mjs`. `lyn.js`, `blocks.js`, `nav.js` and `manifest.json` changed.
- **Probes.** Both probes print only `[ok]` after the fixes.

## Behavior changes for app authors

1. **`LynDb.Model` needs `fillable(...)`** (or `guarded(...)`, or `guarded()` to opt out) before `create`/`updateById` will write. Disallowed keys get a `400`, and invalid identifiers anywhere in the query builder throw.
2. **No built-in session key.**
   - Without `LYN_APP_SECRET`, dev uses a random per-process key, so sessions end on restart.
   - `lynj serve --prod`, and `APP_ENV=production`/`prod`, now count as production, so a missing secret is an error there.
   - Tokens without `_exp` are refused.
3. **Studio** also needs a local `Host` and no proxy headers. Use `studio_hosts` for dev host names; `studio_remote` lifts every check.
4. **The `jobs` live channel is closed** unless you `allow("jobs")`. Job ids are now 36 characters.
5. **`onclick={…}`-style lowercase handlers and `srcdoc={…}` are compile errors.** Use `onClick={…}`.
6. **`navigate()` and client `Page.redirect` refuse non-`http(s)` URLs.**
7. **Service mesh.**
   - A node with `LYN_SERVICE_SECRET` rejects bad signatures.
   - `--service` / `service_only` rejects unsigned RPC.
   - A V2 signature works once.
8. **Endpoint CSRF.** Unsafe endpoint requests whose `Origin` names another host get `403` when the browser sends no `Sec-Fetch-Site`.
9. **RPC/endpoint arguments are strict.** Bad, out-of-range or extra arguments get `400`, not `500` or a wrapped value.
10. **JSON bodies** with trailing data or more than 256 levels of nesting are invalid.
11. **500 responses** carry `"ref"`, and the stack trace goes to stderr.
