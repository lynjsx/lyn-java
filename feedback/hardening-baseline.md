# Common hardening baseline (H-01 to H-35)

Date: 2026-12-16 · Branch: `common-hardening` (from `main` at `f995510`) · Checklist: the cross-port baseline, which is the union of the fixes that landed in at least one of the six Lyn ports.

Each item was checked against the code, not the docs. Plausible gaps were confirmed with a probe or a failing test before the fix. Feedback #1 and #2 had already closed most of the HTTP, Studio, mass-assignment, SMTP and upload items. This pass found gaps mainly in newer code (Lyn Admin), in partial fixes (V2 mesh signatures, `X-Forwarded-For`), and in the browser runtime (prototype pollution, `srcset`).

**Result:** 13 Met, 21 Gap (all fixed), 1 N/A.

**Tests:** new group "Common hardening baseline" (`src/test/java/dev/lyn/CommonHardeningTest.java`, 89 assertions), plus new browser-runtime checks in `test/node_security_test.mjs`. Suite: 29 groups, 1,021 assertions, all passing on JDK 17.0.19 and JDK 27 (main sources compiled `--release 8`). Before this pass: 28 groups, 932 assertions.

To run the suite, compile `src/main/java` with `javac --release 8` into `build/classes`, copy `runtime/dist/*` to `build/classes/dev/lyn/runtime/dist/` and `src/main/resources/.` to `build/classes/`, compile `src/test/java` into `build/test-classes`, then run `java -cp build/classes:build/test-classes dev.lyn.LynJavaTestSuite`. The suite also runs the Node runtime tests. Run them alone with `node test/node_security_test.mjs runtime/dist/lyn.js`.

## Status

"Test" names the check in `CommonHardeningTest` (CHT) or `test/node_security_test.mjs` (node).

| ID | Before | What changed | Test |
|----|--------|--------------|------|
| H-01 Dev tooling | Gap (partial) | Studio already required dev mode, a loopback peer, a local `Host` and no proxy headers. It now also refuses `Sec-Fetch-Site: cross-site` and any non-local `Origin`, GET included (`LynApp.studioAllowed`). Lyn Java has no dev proxy and no CORS feature, so those parts don't apply. Lyn Admin already checks loopback, `Host` and proxy headers. | CHT `studioCrossSiteAndProductionConfig` |
| H-02 Production detection | Gap | The explicit `LynConfig(...)` constructor (used by Spring/Servlet embedding) now honours `LYN_ENV=production`, like `load()` does. Before, dev error pages and Studio could stay on in production. Admin `api/invoke` showed exception text whenever `allowLoopbackDev` was set, even with `dev: false`. It now shows it only in dev, and logs the stack trace to stderr otherwise (`AdminPanel.apiInvoke`). | CHT `studioCrossSiteAndProductionConfig` |
| H-03 Signing secret | Gap | Production refused a missing secret but only warned about a short one. `LynAuth.secret()` now throws in production when `LYN_APP_SECRET` is under 32 bytes. Dev still uses a random per-process key. | CHT `secretsPurposesAndRevocation` |
| H-04 Health disclosure | Met | Already done (feedback #1, SEC-17). | existing |
| H-05 Security headers | Gap | Added `Cross-Origin-Opener-Policy: same-origin` to the defaults, and opt-in HSTS (`"hsts": true` or a max-age), sent only on HTTPS requests (`LynApp.hardenResponse`/`handle`). A request counts as HTTPS when the servlet says `isSecure()`, or when a trusted proxy sends `X-Forwarded-Proto: https`. | CHT `headersLimitsAndRequestTargets` |
| H-06 Request limits | Gap | RPC calls and `application/json` bodies now have their own 1 MiB limit (`max_json_bytes`, `LynConfig.bodyLimitFor`). `DevServer` and `ServletAdapter` apply it from `Content-Length` before reading the body. The 10 MiB upload limit, JSON depth 256 and 1,000 multipart parts were already in place. | CHT `headersLimitsAndRequestTargets` (in-app and over TCP) |
| H-07 CSRF | Met | Already done (`X-Lyn-Rpc` header, cross-site `Sec-Fetch-Site`/`Origin` refused on unsafe endpoints; feedback #1 and #2). | existing |
| H-08 Header splitting | Met | Already done (every header sanitized after middleware, SEC-13). | existing |
| H-09 Open redirects | Gap | `DevServer` routed `GET //evil/admin` as `/admin` and accepted absolute-form targets. Now `//host/...` keeps its full path (so it gets a 404) and absolute-form gets a 400. `Page.redirect` used to follow any URL. It now allows only local paths, relative URLs, the request's own host and `redirect_hosts`, and sends anything else to `/` with a log line. The new `Page.redirectExternal(url)` leaves the site on purpose (`http`/`https` only). In the browser, a compiled `Page.redirect` refuses another origin (`navigate(..., { sameOrigin: true })` in `lyn.js` and `nav.js`). Lyn Java has no trailing-slash redirect. | CHT `redirectsAndPageRateLimit`, `headersLimitsAndRequestTargets`; node (sameOrigin) |
| H-10 Static files | Met | Already done (SEC-16). Now also checked over TCP with `%2e%2e`. | CHT `headersLimitsAndRequestTargets` |
| H-11 Session cookies | Gap | Cookie flags and expiry were already done (R2-13). Logout couldn't invalidate a stateless token. Every token now carries a random `_jti`. `LynAuth.revokeToken(token)` revokes it (in-memory store by default, pluggable through `useRevocationStore`). Admin logout now revokes its cookie's token. The admin cookie is now `Secure` in production even when no `X-Forwarded-Proto` arrives. Each sign-in mints a new token. | CHT `secretsPurposesAndRevocation`, `adminSessionsAndPasswords` |
| H-12 Client IP | Gap | Added `trusted_proxies` (`lyn.json`) and `LYN_TRUSTED_PROXIES`, with IPs and CIDR (IPv4/IPv6) and never a DNS lookup. `X-Forwarded-For` is read right to left, skipping trusted hops. `X-Real-IP` and `X-Forwarded-Proto` count only from a trusted peer. The result is `LynRequest.clientIp()` (`LynApp.resolveClient`). Studio's loopback check still uses the real socket peer. | CHT `redirectsAndPageRateLimit` |
| H-13 Guards fail closed | Gap | `@RateLimit` on a page component was parsed and silently ignored. It is now enforced like on RPCs and endpoints (429; `CompEntry.rateLimit`, `LynApp.checkPageAuth`). Users without permissions were already denied, and `@Auth`/`@Permission` already applied to pages. | CHT `redirectsAndPageRateLimit` |
| H-14 Rate limiting | Gap (partial) | Limits now key on the trusted client IP (H-12), so all users behind a proxy no longer share one bucket. The admin login-attempt map grew without bound; it is now pruned past 10,000 keys. RPC buckets were already pruned. | CHT `redirectsAndPageRateLimit` |
| H-15 Passwords | Gap | PBKDF2 600k, bounded iterations and constant-time compare were already in place. But the admin login's dummy hash for unknown accounts used 10,000 iterations against 600,000 for real accounts, a timing oracle for which emails exist. It now uses the default cost. The admin login now also re-hashes a DB user's password when `needsRehash` says so. | CHT `adminSessionsAndPasswords` |
| H-16 Constant time, CSPRNG | Met | `MessageDigest.isEqual` everywhere and `SecureRandom` only (`Math.random` is used only for reconnect jitter). | existing |
| H-17 Token purpose | Gap | Tokens had no purpose, and the admin cookie accepted any app session token signed with the same key. New `LynAuth.signToken(purpose, ...)` and `verifyToken(purpose, ...)` add `_aud`. `encodeSession`/`decodeSession` use `session`, and the admin cookie uses `admin`. Tokens without `_aud` are refused. | CHT `secretsPurposesAndRevocation`, `adminSessionsAndPasswords` |
| H-18 Service mesh | Gap | V2 signed only the timestamp and body. New `X-Lyn-Service-Sig-V3` signs the timestamp, method, RPC path and body, and is the only signature `verifyRequest` accepts. `LynService.call` sends V3, plus V2 and the legacy header for older nodes. The replay cache and refusing a `--service` node without a key were already in place. | CHT `serviceSignatureCoversMethodAndPath`; suite SEC-20/R2-07 tests moved to V3 |
| H-19 Live channels | Met | Already done: empty list returns nothing, `authorize`, reserved `jobs` channel, 128-bit job ids (SEC-09, R2-04). | existing |
| H-20 OAuth | N/A | Lyn Java ships only `pkcePair()` and `oauthAuthorizeUrl()` helpers, with no callback, state store or account linking. | - |
| H-21 Mass assignment | Met | Already done (R2-03). Admin `api/invoke` dispatches only to discovered handlers by id. | existing |
| H-22 SQL | Met | Identifiers are validated, values are bound or hex-encoded on the SQLite CLI, and there is no string-built SQL from input (SEC-08, R2-03). Lyn Java has no transaction helper, so that part doesn't apply. | existing |
| H-23 Validation | Gap | `min`/`max` always compared string length (`int|min:1` rejected `5`), and unknown rules passed silently. With `int`/`integer`/`numeric` (or a numeric value), `min`/`max` now compare the number. Added the `integer`, `numeric`, `string` and `nullable` rules. An unknown rule now throws `IllegalArgumentException` (`LynBase.validate`). | CHT `validationAndAttributes` |
| H-24 RPC arguments | Met | Already done (strict coercion, extra arguments refused, R2-09). RPC returns only `result`. | existing |
| H-25 URL attributes | Gap | `srcset`/`imagesrcset` weren't checked. Every candidate URL now goes through the same scheme check on the server (`LynBase.sanitizeSrcset`) and in the browser (`safeSrcset` in `lyn.js`). `navigate()`, `on*`/`srcdoc` and the other URL attributes were already done. | CHT `validationAndAttributes`; node |
| H-26 Prototype pollution | Gap | `php.put($a['__proto__']['x'] = ...)`, `php.add` and writes through reactive state could reach `Object.prototype`. `lyn.js` now writes prototype keys as own data properties and reads them own-only (`setOwn`, `getOwn`, `copyOwn`, used in `put`, `add`, `append`, the reactive proxy, and the initial props/state copy). `java.js` `withKey` does the same. Java maps are unaffected. | node (5 checks) |
| H-27 State JSON | Met | Already done (SEC-11). Java strings can't hold invalid UTF-8; lone surrogates encode to `?`. | existing |
| H-28 SMTP | Met | Already done (SEC-12, R2-15): STARTTLS never downgrades, AUTH only over TLS, hostname verification, CR/LF refused, dot-stuffing and CRLF normalisation. | existing |
| H-29 Uploads | Met | Already done (`safeName()` from sniffed type, `safeFilename()`, R2-11). | existing |
| H-30 Storage | Gap | `LynCache.FileStore` and the `LynQueue` disk store now create directories `0700` and files `0600` (`Java8.createPrivateDirectories`/`writePrivate`); queue payloads and cache values can hold personal data. `S3Disk` now refuses `.`/`..` segments and control characters in keys, which a path-style endpoint would resolve into another bucket. LocalDisk traversal and symlinks were already blocked, and S3 URLs already expire. | CHT `storageFilesAndOutbound` |
| H-31 Outbound HTTP | Gap (partial) | TLS verification and timeouts were already on. `Java8.httpRequest` (S3, mesh) now never follows redirects, so a signed request isn't re-sent to a host the caller didn't choose. S3 key path injection is fixed (H-30). | CHT `storageFilesAndOutbound` |
| H-32 SECURITY.md | Gap | Added `SECURITY.md`: GitHub private vulnerability reporting, supported versions, scope, and no personal email address. | - |
| H-33 Dependabot | Gap | Added `.github/dependabot.yml`: Maven and npm, weekly. There is no `.github/workflows`, so no github-actions entry. | - |
| H-34 .gitignore | Gap | Added `.env.*` (keeping `.env.example`), `*.pem`, `*.key`, `*.p12`, `*.jks`, `*.sqlite*`, `*.db`, `/storage/`, `coverage/` and `*.exec`. No tracked file becomes ignored. | - |
| H-35 Dependency audit | Met | `npm audit --omit=dev` and `npm audit`: 0 vulnerabilities (the only package is the dev dependency `terser`). Maven: `pom.xml` declares no dependencies and no explicit plugins, so there is nothing to check against OSV. | - |

Runtime build: `runtime/dist` was rebuilt with `node runtime/build.mjs` (`lyn.js`, `nav.js`, `java.json`, `manifest.json`).

## Upgrade notes

Apps will notice these behaviour changes:

1. **Sessions sign in again once.** Tokens now carry a purpose (`_aud`), and tokens made before this version are refused. That covers app sessions and the Lyn Admin cookie. For reset or verification links, use `LynAuth.signToken("password-reset", ...)` and `verifyToken(...)`, not `encodeSession`.
2. **Production refuses a `LYN_APP_SECRET` shorter than 32 bytes.**
3. **`Page.redirect` stays on your site.** Another host, `//host`, `/\host` and non-web schemes become `/`, and a line goes to stderr. Use `Page.redirectExternal(url)` or list hosts in `redirect_hosts`. In browser handlers, `Page.redirect` likewise refuses another origin.
4. **RPC and JSON bodies over 1 MiB get 413.** Raise `max_json_bytes` if an endpoint takes large JSON. Uploads keep `max_body_bytes` (10 MiB).
5. **`Cross-Origin-Opener-Policy: same-origin` by default.** Pages that need `window.opener` across origins (OAuth or payment popups) should set `same-origin-allow-popups` themselves.
6. **Service mesh: upgrade callers and service nodes together.** Nodes now accept only `X-Lyn-Service-Sig-V3`. Callers still send V2 for older nodes. The legacy body-only header from other ports is still checked on non-service nodes.
7. **Behind a reverse proxy, set `trusted_proxies`** (or `LYN_TRUSTED_PROXIES`). Otherwise rate limits and HSTS see only the proxy. `X-Forwarded-For` from untrusted peers is ignored, as before.
8. **`@RateLimit` on page components is now enforced** (429).
9. **`validate()`:** unknown rules throw `IllegalArgumentException`. With `int`/`integer`/`numeric`, `min`/`max` compare values, not lengths.
10. **The explicit `LynConfig(...)` constructor follows `LYN_ENV=production`** (dev mode and Studio off), like `LynConfig.load`.
11. **Studio** answers a cross-site or foreign-`Origin` request with 404 (a cross-site POST got 403 before).
12. **`DevServer`** answers absolute-form request targets (`GET http://host/path`) with 400, and `//host/path` no longer routes as `/path`.
13. **The Lyn Admin cookie is `Secure` in production.** Over plain-HTTP production, admin sign-in won't stick.
14. **Outbound requests** through `Java8.httpRequest` (`S3Disk`, `LynService`) no longer follow redirects.
15. **`S3Disk` keys** with `.`/`..` segments or control characters throw `IllegalArgumentException`.
16. **Cache and queue files** are now owner-only (`0600`, directories `0700`). A worker running as a different user needs the same user or a group-readable directory set up by the operator.

## Left open

- **Revocation is per process by default.** With several app nodes, plug a shared store into `LynAuth.useRevocationStore(...)`; no Redis-backed store ships yet. There is no "revoke all of a user's sessions" call either (Lyn PHP has `revokeUserTokens`).
- **No default Content-Security-Policy.** It needs nonces for the inline island scripts (`BrowserRuntime.runtimeTags`). This was already a follow-up in feedback #1.
- **Rate-limit buckets are evicted when idle (over 1 hour) but have no hard cap.** A flood of distinct addresses inside an hour can still grow the map. A hard cap would let an attacker reset other users' buckets, so it was left as is.
- **`data:image/...` URLs are allowed on every URL attribute, not only `<img src>`.** They can't run script, so this was left as is.
- **H-20 (OAuth):** if a login flow is added, it must use only provider-verified emails and bind `state` to the session, single-use.
- **Outbound response bodies are read without a size cap** (`Java8.httpRequest`), so an S3 object or mesh response is buffered whole.
- **No Maven vulnerability scanner was run** (OWASP dependency-check needs the network and a plugin). With zero declared dependencies there is nothing for it to find.
