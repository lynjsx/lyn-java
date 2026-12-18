package dev.lyn;

import dev.lyn.LynErrors.*;
import dev.lyn.LynProject.*;
import dev.lyn.auth.LynAuth;
import dev.lyn.compiler.Analyzer.*;
import dev.lyn.env.LynEnv;
import dev.lyn.events.LynEvents;
import dev.lyn.http.*;
import dev.lyn.integration.ServletAdapter;
import dev.lyn.integration.SpringBootAdapter;
import dev.lyn.json.LynJson;
import dev.lyn.queue.LynQueue;
import dev.lyn.runtime.*;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.*;
import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Deep coverage tests for Lyn runtime, HTTP layer, project loader, testing harness,
 * and Servlet/SpringBoot adapters.
 */
public final class RuntimeAndHttpCoverageTest {
    private static int assertions = 0;

    private RuntimeAndHttpCoverageTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        testLynBaseAndZIndexAndContextStore();
        testPageLiveHubComponentContextSourceMapErrors();
        testServerRegistryAndCoercion();
        testBrowserRuntimeAndConfigAndBuildDirs();
        testRequestResponseUploadedFileAndServlet();
        testLynAppProjectTesterDevServerAndSpring();
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("RuntimeAndHttpCoverageTest failed: " + msg);
    }

    private static void assertEq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void expectThrows(Class<? extends Throwable> exType, RunnableWithEx fn, String msg) {
        assertions++;
        try {
            fn.run();
        } catch (Throwable t) {
            if (exType.isInstance(t)) return;
            throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but got " + t.getClass().getName() + ": " + t.getMessage(), t);
        }
        throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but nothing was thrown");
    }

    private interface RunnableWithEx { void run() throws Exception; }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try {
            Files.walk(dir).sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
            });
        } catch (IOException ignored) {}
    }

    /** Subclass of LynBase to exercise protected static stdlib/rendering helpers directly. */
    private static final class BaseProbe extends LynBase {
        static void exerciseAll() {
            // _renderAttr: non-bool Boolean true/false, style Map with camelCase + null + empty
            assertEq(" data-ok=\"true\"", _renderAttr("data-ok", Boolean.TRUE), "Boolean true attr");
            assertEq("", _renderAttr("data-ok", Boolean.FALSE), "Boolean false attr");
            Map<String, Object> st = new LinkedHashMap<>();
            st.put("backgroundColor", "red");
            st.put("ignored", null);
            assertEq(" style=\"background-color: red\"", _renderAttr("style", st), "style map attr");
            assertEq("", _renderAttr("style", Collections.emptyMap()), "empty style map");

            // _prop lenient String fallback vs non-String HttpError rethrow
            Map<String, Object> badProps = Java8.<String, Object>mapOf("s", Java8.listOf(1, 2), "n", "notanint");
            assertEq("[1, 2]", _prop(badProps, "s", "", String.class), "_prop lenient String");
            expectThrows(HttpError.class, () -> _prop(badProps, "n", 0, Integer.class), "_prop rethrows non-String HttpError");

            // _contextGet without & with active context (covers ContextStore too!)
            assertEq("fallback", _contextGet("theme", "fallback"), "_contextGet outside ctx");
            ContextStore cs = new ContextStore();
            ComponentContext ctx = new ComponentContext(cs, LiveHub.global(), null);
            ComponentContext.withContext(ctx, () -> {
                assertEq("dark", _contextGet("theme", "dark"), "_contextGet sets default");
                assertEq("dark", _contextGet("theme", "other"), "_contextGet reads stored");
                ok(cs.has("theme"), "ContextStore.has");
                assertEq("dark", cs.all().get("theme"), "ContextStore.all");
                assertEq("def", cs.get("missing", "def"), "ContextStore.get missing");
                return null;
            });

            // truthy, ne, get (List, bounds, fallback), size/len/isEmpty, contains
            ok(truthy(new Object()), "truthy Object");
            ok(ne("a", "b") && !ne(1, "1"), "ne");
            List<String> lst = Java8.listOf("x", "y");
            assertEq("y", get(lst, 1), "get list in bounds");
            assertEq("fb", get(lst, 9, "fb"), "get list out of bounds");
            assertEq("fb", get(123, "k", "fb"), "get non-map/list fallback");
            assertEq(2, size(Java8.mapOf("a", 1, "b", 2)), "size map");
            assertEq(3, len("abc"), "len string");
            assertEq(0, size(42), "size non-collection");
            ok(isEmpty("") && !isEmpty("a"), "isEmpty");
            ok(contains("hello world", "world"), "contains string");

            // find, any, count, concat, sort (1-arg & 2-arg), reverse(String), sum(2-arg), slice(2-arg)
            List<Integer> nums = Java8.listOf(3, 1, 2);
            assertEq(2, find(nums, x -> x == 2), "find match");
            assertEq(null, find(nums, x -> x == 9), "find miss");
            assertEq(null, find((Collection<Integer>) null, x -> true), "find null");
            ok(any(nums, x -> x == 3) && !any(nums, x -> x == 9), "any");
            assertEq(2, count(nums, x -> x >= 2), "count");
            assertEq(Java8.listOf(3, 1, 2, 4), concat(nums, 4), "concat");
            assertEq(Java8.listOf(1, 2, 3), sort(nums), "sort 1-arg");
            assertEq(Java8.listOf(3, 2, 1), sort(nums, (a, b) -> Integer.compare(b, a)), "sort 2-arg");
            assertEq("cba", reverse("abc"), "reverse string");
            assertEq(12.0, sum(nums, x -> x * 2), "sum 2-arg");
            assertEq(Java8.listOf(1, 2), slice(nums, 1), "slice 2-arg");

            // ZIndex through LynBase + direct null/non-matching edge cases
            ZIndex.reset();
            assertEq(1300, zIndex("modal"), "zIndex 1-arg");
            assertEq(1305, zIndex("modal", 5), "zIndex 2-arg");
            assertEq(0, ZIndex.layer(null, 0), "ZIndex.layer null");
            int z1 = zIndexNext("modal");
            int z2 = zIndexNext("modal");
            assertEq(1301, z1, "zIndexNext 1");
            assertEq(1302, z2, "zIndexNext 2");
            zIndexRelease("modal", 9999); // non-matching no-op
            zIndexRelease("modal", z2);
            assertEq(1302, zIndexNext("modal"), "zIndexNext after release");
            ok(ZIndex.next(null) == 1303, "ZIndex.next(null) defaults to modal");
            ZIndex.release(null, 1303);

            // Framework helpers: liveNotify 1-arg, navigate, env, dispatchJob, jobProgress, emitEvent, isAllowed/is_allowed 2-arg
            LiveHub.Event ev = liveNotify("ping");
            ok(ev != null && "ping".equals(ev.channel()), "liveNotify 1-arg");
            navigate("/a");
            navigate("/a", Java8.<String, Object>mapOf("shallow", true));
            LynEnv.set("COV_TEST_K", "v");
            assertEq("v", env("COV_TEST_K", "d"), "env()");
            LynEnv.unset("COV_TEST_K");

            LynQueue.reset();
            String jid = dispatchJob("noop", Java8.<String, Object>mapOf("k", 1));
            ok(jobProgress(jid) != null, "dispatchJob + jobProgress");
            LynQueue.reset();

            AtomicInteger evHits = new AtomicInteger();
            LynEvents.reset();
            LynEvents.on("cov.ev", p -> evHits.incrementAndGet());
            emitEvent("cov.ev", Java8.<String, Object>mapOf("x", 1));
            assertEq(1, evHits.get(), "emitEvent");
            LynEvents.reset();

            Permissions.reset();
            Permissions.resolveUsing(u -> u != null ? Java8.listOf("posts.edit") : Collections.<String>emptyList());
            Map<String, Object> edUser = Java8.<String, Object>mapOf("id", 1, "role", "editor");
            ok(isAllowed("posts.edit", edUser), "isAllowed 2-arg");
            ok(is_allowed("posts.edit", edUser), "is_allowed 2-arg");
            Permissions.reset();

            // validate("int") failure
            expectThrows(ValidationError.class, () -> validate(
                Java8.<String, Object>mapOf("age", "abc"),
                Java8.stringMap("age", "required|int")
            ), "validate int failure");
        }
    }

    private static void testLynBaseAndZIndexAndContextStore() {
        BaseProbe.exerciseAll();
    }

    private static void testPageLiveHubComponentContextSourceMapErrors() {
        // Page
        Page.reset("Home", "/items/5", Java8.stringMap("q", "yes"), Java8.stringMap("id", "5"));
        assertEq("Home", Page.title(), "Page.title()");
        assertEq(201, Page.status(201), "Page.status");
        Page.header("X-Test", "1");
        assertEq("1", Page.snapshot().headers.get("X-Test"), "Page.header");
        assertEq("/next", Page.redirect("/next"), "Page.redirect 1-arg");
        assertEq("/items/5", Page.path(), "Page.path()");
        assertEq("5", Page.param("id"), "Page.param from route params");
        assertEq("yes", Page.param("q"), "Page.param fallback to query");

        // LiveHub prefix & wildcard allow
        LiveHub hub = new LiveHub(10);
        hub.allow("room", "chat:*");
        ok(hub.isAllowed("room"), "LiveHub exact allow");
        ok(hub.isAllowed("room:42"), "LiveHub prefix allow");
        ok(hub.isAllowed("chat:general"), "LiveHub wildcard allow");
        ok(!hub.isAllowed("other:1"), "LiveHub denied prefix");
        ok(!hub.isAllowed("nope"), "LiveHub denied plain");

        // ComponentContext 0-arg, nested withContext, Island.comp(), islands(), jsonForScript \u2029
        ComponentContext outer = new ComponentContext();
        ComponentContext inner = new ComponentContext();
        outer.registerIsland("i1", "CompA", null, null, null, null, null);
        assertEq("CompA", outer.islands().get(0).comp(), "Island.comp()");
        ComponentContext.withContext(outer, () -> {
            ComponentContext.withContext(inner, () -> {
                ok(ComponentContext.current() == inner, "nested inner ctx");
                return null;
            });
            ok(ComponentContext.current() == outer, "restored outer ctx");
            return null;
        });
        ok(ComponentContext.jsonForScript("a\u2028b\u2029c").contains("\\u2029"), "jsonForScript escapes U+2029");

        // LynCall.run()
        assertEq(null, new LynCall().run("a", 1), "LynCall.run returns null");

        // LynSourceMap.sourceLine
        LynSourceMap.register("dev.lyn.compiled.FakeMap", "/tmp/fake.lynj", "fake.lynj", new int[] { 0, 10, 20 });
        try {
            assertEq(20, LynSourceMap.sourceLine("dev.lyn.compiled.FakeMap", 2), "LynSourceMap.sourceLine hit");
            assertEq(0, LynSourceMap.sourceLine("dev.lyn.compiled.FakeMap", 99), "LynSourceMap.sourceLine oob");
            assertEq(0, LynSourceMap.sourceLine("dev.lyn.compiled.Nope", 1), "LynSourceMap.sourceLine unknown");
        } finally {
            LynSourceMap.unregister("dev.lyn.compiled.FakeMap");
        }

        // LynErrors
        LynException le = new LynException("boom", new IOException("io"));
        assertEq("boom", le.getMessage(), "LynException(msg, cause)");
        assertEq("The given data was invalid.", ValidationError.summary(Java8.<String, Object>mapOf("x", "")), "ValidationError.summary empty msg fallback");
    }

    private enum Color { RED, BLUE }

    public static final class DummyRpcTarget {
        public String withDefaults(String s, boolean b, long l, double d, Object o) {
            return s + "|" + b + "|" + l + "|" + d + "|" + o;
        }
        public String upload(UploadedFile f, String label) {
            return (f != null ? f.filename : "none") + ":" + label;
        }
        public void throwChecked() throws IOException { throw new IOException("checked-io"); }
        public void throwError() { throw new AssertionError("err-boom"); }
    }

    private static void testServerRegistryAndCoercion() throws Exception {
        ServerRegistry reg = new ServerRegistry();
        DummyRpcTarget target = new DummyRpcTarget();

        Method mDef = DummyRpcTarget.class.getMethod("withDefaults", String.class, boolean.class, long.class, double.class, Object.class);
        List<Param> defParams = Java8.listOf(
            new Param("String", "s", "\"hi\\n\\t\\\"\\'\\\\\""),
            new Param("boolean", "b", "true"),
            new Param("long", "l", "42L"),
            new Param("double", "d", "3.5d"),
            new Param("Object", "o", "unknownIdent")
        );
        // 8-arg Entry constructor + has()
        ServerRegistry.Entry eDef = new ServerRegistry.Entry("withDefaults", target, mDef, "f.lynj", 1, defParams, null, null);
        reg.register(eDef);
        ok(reg.has("withDefaults"), "ServerRegistry.has");

        Object defRes = reg.invoke("withDefaults", Collections.<Object>emptyList(), null, "127.0.0.1");
        ok(String.valueOf(defRes).startsWith("hi\n\t\"'\\|true|42|3.5|null"), "invoke default literals");

        // invokeNamed with UploadedFile (provided and from req) + default literal
        Method mUp = DummyRpcTarget.class.getMethod("upload", UploadedFile.class, String.class);
        List<Param> upParams = Java8.listOf(new Param("UploadedFile", "f", null), new Param("String", "label", "\"def\""));
        UploadedFile uf = new UploadedFile("f", "pic.png", "image/png", new byte[] { 1, 2 });
        assertEq("pic.png:def", reg.invokeNamed("upload", target, mUp, upParams, null, null, null,
            Java8.<String, Object>mapOf("f", uf), null, "127.0.0.1", null), "invokeNamed UploadedFile direct");
        assertEq("none:def", reg.invokeNamed("upload", target, mUp, upParams, null, null, null,
            Collections.<String, Object>emptyMap(), null, "127.0.0.1", null), "invokeNamed UploadedFile null");

        // Method throwing checked Exception & Error in both invoke() and invokeNamed()
        Method mChecked = DummyRpcTarget.class.getMethod("throwChecked");
        Method mErr = DummyRpcTarget.class.getMethod("throwError");
        reg.register(new ServerRegistry.Entry("throwChecked", target, mChecked, "f.lynj", 1, Collections.<Param>emptyList(), null, null));
        reg.register(new ServerRegistry.Entry("throwError", target, mErr, "f.lynj", 1, Collections.<Param>emptyList(), null, null));
        expectThrows(RuntimeException.class, () -> reg.invoke("throwChecked", null, null, "127.0.0.1"), "invoke checked wraps");
        expectThrows(AssertionError.class, () -> reg.invoke("throwError", null, null, "127.0.0.1"), "invoke Error rethrows");
        expectThrows(RuntimeException.class, () -> reg.invokeNamed("throwChecked", target, mChecked, null, null, null, null, null, null, "127.0.0.1", null), "invokeNamed checked wraps");
        expectThrows(AssertionError.class, () -> reg.invokeNamed("throwError", target, mErr, null, null, null, null, null, null, "127.0.0.1", null), "invokeNamed Error rethrows");

        // checkAuth without custom authChecker -> 403 when ability fails
        LynAuth.reset();
        Permissions.reset();
        expectThrows(HttpError.class, () -> reg.checkAuth(new AuthAnn("admin.only"), Java8.mapOf("id", 1)), "checkAuth ability 403");

        // Rate limit pruning (exceed MAX_RATE_KEYS = 10_000)
        RateLimitAnn rl = new RateLimitAnn(5, 60);
        for (int i = 0; i <= 10_002; i++) {
            reg.checkRateLimit("rl", rl, "ip-" + i);
        }

        // Coercion: 2-arg coerce, null -> all primitives, short/byte/float/bool-number/char/BigDecimal/BigInteger/Enum/unsupported
        assertEq(12, ServerRegistry.coerce("12", int.class), "coerce 2-arg");
        assertEq(null, ServerRegistry.coerce(null, String.class, "s"), "coerce null String");
        assertEq(false, ServerRegistry.coerce(null, boolean.class, "b"), "coerce null boolean");
        assertEq('\0', ServerRegistry.coerce(null, char.class, "c"), "coerce null char");
        assertEq(0L, ServerRegistry.coerce(null, long.class, "l"), "coerce null long");
        assertEq(0.0, ServerRegistry.coerce(null, double.class, "d"), "coerce null double");
        assertEq(0.0f, ServerRegistry.coerce(null, float.class, "f"), "coerce null float");
        assertEq((short) 0, ServerRegistry.coerce(null, short.class, "sh"), "coerce null short");
        assertEq((byte) 0, ServerRegistry.coerce(null, byte.class, "by"), "coerce null byte");
        assertEq(0, ServerRegistry.coerce(null, int.class, "i"), "coerce null int");

        expectThrows(HttpError.class, () -> ServerRegistry.coerce(Java8.mapOf("a", 1), String.class, "s"), "String rejects Map");
        assertEq((short) 7, ServerRegistry.coerce("7", short.class, "sh"), "coerce short");
        assertEq((byte) 5, ServerRegistry.coerce("5", byte.class, "by"), "coerce byte");
        assertEq(1.5f, ServerRegistry.coerce("1.5", float.class, "f"), "coerce float");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce(Double.MAX_VALUE, float.class, "f"), "float overflow");
        assertEq(true, ServerRegistry.coerce(1, boolean.class, "b"), "bool from 1");
        assertEq(false, ServerRegistry.coerce(0, boolean.class, "b"), "bool from 0");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce(2, boolean.class, "b"), "bool from 2 throws");
        assertEq('A', ServerRegistry.coerce("A", char.class, "c"), "coerce char");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce("AB", char.class, "c"), "char length 2 throws");
        assertEq(new BigDecimal("12.34"), ServerRegistry.coerce("12.34", BigDecimal.class, "bd"), "coerce BigDecimal");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce(Java8.listOf(1), BigDecimal.class, "bd"), "BigDecimal rejects List");
        assertEq(BigInteger.valueOf(99), ServerRegistry.coerce("99", BigInteger.class, "bi"), "coerce BigInteger");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce(Java8.mapOf("a", 1), BigInteger.class, "bi"), "BigInteger rejects Map");
        assertEq(Color.RED, ServerRegistry.coerce("RED", Color.class, "col"), "coerce Enum");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce("GREEN", Color.class, "col"), "Enum bad value throws");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce("x", File.class, "file"), "unsupported target throws");
        assertEq(5L, ServerRegistry.coerce(5.0, long.class, "l"), "integral from whole Double");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce(Double.NaN, int.class, "i"), "integral NaN throws");
        expectThrows(HttpError.class, () -> ServerRegistry.coerce(Java8.mapOf("a", 1), double.class, "d"), "decimal Map throws");
        assertEq(Boolean.FALSE, ServerRegistry.parseDefaultLiteral("false"), "parseDefaultLiteral false");
        assertEq(null, ServerRegistry.parseDefaultLiteral("null"), "parseDefaultLiteral null");
    }

    private static void testBrowserRuntimeAndConfigAndBuildDirs() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-br-cov-");
        Path origDist = BrowserRuntime.resolveDistDir();
        try {
            // Custom dist dir with transitive helper dependency in java.json + classpath fallback for lyn.js
            Path customDist = tmp.resolve("dist");
            Files.createDirectories(customDist);
            Java8.writeString(customDist.resolve("java.json"),
                "{\"helpers\":{\"h1\":\"function h1(){return h2();}\",\"h2\":\"function h2(){return 1;}\"},"
                + "\"functions\":{\"f1\":\"f1:()=>h1()\"},\"needs\":{\"f1\":[\"h1\"],\"h1\":[\"h2\"],\"h2\":[]}}");
            BrowserRuntime.setDistDir(customDist);
            String emitted = BrowserRuntime.emitJavaHelpers(Java8.listOf("f1"));
            ok(emitted.contains("function h2()") && emitted.contains("function h1()"), "transitive helper dependencies emitted");
            // lyn.js is not in customDist -> falls back to classpath resource (lines 41-44)
            String lynJs = BrowserRuntime.assetJs("lyn");
            ok(lynJs != null && !lynJs.isEmpty(), "BrowserRuntime classpath fallback for lyn.js");
            assertEq("", BrowserRuntime.assetJs("nonexistent_asset_xyz"), "BrowserRuntime missing asset returns empty");

            // 10-arg LynConfig constructor with relative & null paths
            LynConfig cfg10 = new LynConfig(tmp, Paths.get("my-ui"), null, Paths.get("my-cache"),
                "T", "mpa", "/rpc", "/live", false, false);
            assertEq(tmp.toAbsolutePath().normalize().resolve("my-ui"), cfg10.uiDir, "LynConfig 10-arg relative uiDir");
            assertEq(tmp.toAbsolutePath().normalize().resolve("public"), cfg10.publicDir, "LynConfig 10-arg null publicDir");

            // BuildDirs.sweepAbandoned on non-existent path (catches IOException)
            assertEq(0, BuildDirs.sweepAbandoned(tmp.resolve("does-not-exist")), "BuildDirs.sweepAbandoned nonexistent");
        } finally {
            BrowserRuntime.setDistDir(origDist);
            deleteTree(tmp);
        }
    }

    private static void testRequestResponseUploadedFileAndServlet() throws Exception {
        // LynResponse 1-arg html + text
        LynResponse rh = LynResponse.html("<p>hi</p>");
        assertEq(200, rh.status, "LynResponse.html 1-arg");
        LynResponse rt = LynResponse.text("plain", 202);
        assertEq(202, rt.status, "LynResponse.text");

        // LynRequest: url-encoded form, non-multipart files(), param from json, multipart with \n endings
        LynRequest formReq = new LynRequest("POST", "/f", "", Java8.stringMap("Content-Type", "application/x-www-form-urlencoded"),
            "a=1&b=two".getBytes(StandardCharsets.UTF_8), "127.0.0.1");
        assertEq("1", formReq.form().get("a"), "url-encoded form()");
        assertEq(0, formReq.files().size(), "non-multipart files() empty");

        LynRequest jsonReq = new LynRequest("POST", "/j", "", Java8.stringMap("Content-Type", "application/json"),
            "{\"k\":\"v\"}".getBytes(StandardCharsets.UTF_8), "127.0.0.1");
        assertEq("v", jsonReq.param("k"), "param() reads from JSON body");

        String mpBody = "--B\nContent-Disposition: form-data; name=\"f\"\n\nval\n--B--\n";
        LynRequest lfMp = new LynRequest("POST", "/m", "", Java8.stringMap("Content-Type", "multipart/form-data; boundary=B"),
            mpBody.getBytes(StandardCharsets.ISO_8859_1), "127.0.0.1");
        assertEq("val", lfMp.form().get("f"), "multipart with LF endings");

        // UploadedFile: size(), >200 char safeFilename with ext, detectedType xml & plain, toJsonValue
        String longName = Java8.repeat("a", 210) + ".png";
        UploadedFile bigNameFile = new UploadedFile("av", longName, "text/plain", "hello plain".getBytes(StandardCharsets.UTF_8));
        assertEq(11, bigNameFile.size(), "UploadedFile.size()");
        String safe = bigNameFile.safeFilename();
        ok(safe.length() == 200 && safe.endsWith(".png"), "safeFilename truncates to 200 preserving ext");
        assertEq("text/plain", bigNameFile.detectedType(), "detectedType text/plain");
        @SuppressWarnings("unchecked")
        Map<String, Object> jf = (Map<String, Object>) bigNameFile.toJsonValue();
        assertEq("av", jf.get("field"), "UploadedFile.toJsonValue");

        UploadedFile xmlFile = new UploadedFile("doc", "a.xml", "application/xml", "<?xml version=\"1.0\"?><r/>".getBytes(StandardCharsets.UTF_8));
        assertEq("application/xml", xmlFile.detectedType(), "detectedType application/xml");

        // ServletAdapter 413 (TooLargeException) and 400 (bad Content-Length)
        Path tmp = Files.createTempDirectory("lyn-srv-cov-");
        try {
            LynConfig cfg = new LynConfig(tmp);
            cfg.maxBodyBytes = 10;
            LynApp app = new LynApp(cfg);
            try {
                MockServletRes res413 = new MockServletRes();
                ServletAdapter.dispatch(app, new MockServletReq("POST", "/_lyn/rpc", "50", "12345"), res413, null);
                assertEq(413, res413.status, "ServletAdapter 413 on Content-Length > max");

                MockServletRes res400 = new MockServletRes();
                ServletAdapter.dispatch(app, new MockServletReq("POST", "/_lyn/rpc", "not-a-num", ""), res400, null);
                assertEq(400, res400.status, "ServletAdapter 400 on invalid Content-Length");
            } finally {
                app.project().close();
            }
        } finally {
            deleteTree(tmp);
        }
    }

    public static final class MockServletReq {
        private final String method, uri, cl, body;
        MockServletReq(String method, String uri, String cl, String body) {
            this.method = method; this.uri = uri; this.cl = cl; this.body = body;
        }
        public String getMethod() { return method; }
        public String getRequestURI() { return uri; }
        public String getQueryString() { return ""; }
        public String getRemoteAddr() { return "127.0.0.1"; }
        public Enumeration<String> getHeaderNames() {
            Vector<String> v = new Vector<>();
            if (cl != null) v.add("Content-Length");
            return v.elements();
        }
        public String getHeader(String name) { return "Content-Length".equalsIgnoreCase(name) ? cl : null; }
        public InputStream getInputStream() { return new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)); }
    }

    public static final class MockServletRes {
        int status;
        final Map<String, String> headers = new LinkedHashMap<>();
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        public void setStatus(int s) { this.status = s; }
        public void setHeader(String k, String v) { headers.put(k, v); }
        public OutputStream getOutputStream() { return out; }
    }

    private static void testLynAppProjectTesterDevServerAndSpring() throws Exception {
        Path tmp = Files.createTempDirectory("lyn-app-cov-");
        try {
            // 1) Empty project rebuild (paths.isEmpty() branch)
            LynConfig emptyCfg = new LynConfig(tmp.resolve("empty"));
            LynProject emptyProj = new LynProject(emptyCfg).load();
            ok(!emptyProj.versionHash().isEmpty(), "empty project rebuild sets versionHash");
            emptyProj.close();

            // 2) Full project exercising LynApp, LynProject, DevServer, SpringBootAdapter, LynAppTester
            Path projRoot = tmp.resolve("app");
            Path uiPages = projRoot.resolve("ui/pages");
            Path uiApi = projRoot.resolve("ui/api");
            Files.createDirectories(uiPages);
            Files.createDirectories(uiApi);

            // Page with @Route("/custom/{id}"), Page.redirect, full <html><title> without </body>, @Permission with fallback & without fallback
            Java8.writeString(uiPages.resolve("index.lynj"), String.join("\n",
                "@Route(\"/custom/{id}\")",
                "public LynNode CustomPage(String id) {",
                "    Page.title(\"Custom \" + id);",
                "    return (<html><head><title>Old</title></head><h1>Hi {id}</h1></html>);",
                "}",
                "public LynNode HomePage() {",
                "    var c = state(1);",
                "    return (<button onClick={() -> { c = c + 1; }}>Count {c}</button>);",
                "}"
            ));
            Java8.writeString(uiPages.resolve("redir.lynj"), String.join("\n",
                "public LynNode RedirPage() {",
                "    Page.redirect(\"/dest\", 301);",
                "    return (<p>moving</p>);",
                "}"
            ));
            Java8.writeString(uiPages.resolve("secret.lynj"), String.join("\n",
                "@Permission(\"secret.view\")",
                "public LynNode SecretPage() { return (<p>Top Secret</p>); }"
            ));
            Java8.writeString(uiPages.resolve("soft.lynj"), String.join("\n",
                "@Permission(key = \"secret.view\", fallback = \"DeniedFallback\")",
                "public LynNode SoftPage() { return (<p>Soft</p>); }"
            ));
            Java8.writeString(uiPages.resolve("crash.lynj"), String.join("\n",
                "public LynNode CrashPage() {",
                "    if (true) throw new IllegalStateException(\"boom-comp\");",
                "    return (<p>never</p>);",
                "}"
            ));
            Java8.writeString(uiApi.resolve("fns.lynj"), String.join("\n",
                "public Object valFail(String email) {",
                "    return validate(mapOf(\"email\", email), stringMap(\"email\", \"required|email\"));",
                "}",
                "public LynNode ValButton() { return (<button onClick={() -> { valFail(\"x\"); }}>Check</button>); }",
                "@Route(path = \"/api/item/:id\", methods = {\"GET\", \"POST\"})",
                "public Map<String, Object> itemEp(String id, String tag = \"std\") {",
                "    if (\"boom\".equals(id)) throw new IllegalStateException(\"ep-boom\");",
                "    return mapOf(\"id\", id, \"tag\", tag, \"items\", listOf(\"a\", \"b\"));",
                "}",
                "@Route(path = \"/api/nocontent\", methods = {\"GET\"})",
                "public LynResponse noContent() {",
                "    return new LynResponse(204, Collections.<String, String>emptyMap(), new byte[0]);",
                "}"
            ));

            LynConfig cfg = LynConfig.load(projRoot);
            cfg.dev = true;
            cfg.studio = true;
            LynApp app = new LynApp(cfg);
            try {
                ok(app.studio() != null, "app.studio()");
                app.admin();
                ok(app.adminPanel() != null, "app.admin() 0-arg");
                app.admin("admin.use", "Custom Admin");
                app.disableAdmin();
                assertEq(null, app.adminPanel(), "app.disableAdmin()");

                LynAppTester t = new LynAppTester(app);
                ok(t.app() == app, "LynAppTester.app()");

                // /_lyn/hmr
                Map<String, String> hmrFp = app.project().hmrFingerprint();
                t.get("/_lyn/hmr").assertOk()
                 .assertHeader("Cache-Control", "no-store")
                 .assertJsonPath("code", hmrFp.get("code"))
                 .assertJsonPath("css", hmrFp.get("css"))
                 .assertJsonPath("version", hmrFp.get("code"));

                // @Route("/custom/{id}") + full HTML <title> replacement & no </body>
                t.get("/custom/99").assertOk().assertSee("<title>Custom 99</title>");

                // Page.redirect -> 301
                LynAppTester.Result rRedir = t.get("/redir").assertStatus(301);
                assertEq("/dest", rRedir.header("Location"), "Page.redirect Location");
                ok(rRedir.response().status == 301, "Result.response()");

                // @Permission on page: 401 guest, 302 with loginPath, 403 logged in without perm, fallback string render
                Permissions.reset();
                t.get("/secret").assertStatus(401);
                cfg.loginPath = "/signin";
                t.get("/secret?a=1").assertStatus(302).assertHeader("Location", "/signin?next=");
                cfg.loginPath = null;
                t.actingAs(Java8.mapOf("id", 1, "role", "guest")).get("/secret").assertStatus(403);
                t.guest().get("/soft").assertOk().assertSee("DeniedFallback");
                Permissions.reset();

                // Invalid Origin URI in isCrossSite -> 403
                t.request("POST", "/_lyn/rpc",
                    Java8.stringMap("Content-Type", "application/json", "X-Lyn-Rpc", "1", "Origin", "http://[invalid-uri"),
                    "{\"fn\":\"valFail\",\"args\":[\"a@b.com\"]}".getBytes(StandardCharsets.UTF_8))
                 .assertStatus(403);

                // Empty/invalid RPC JSON body -> 400
                t.request("POST", "/_lyn/rpc",
                    Java8.stringMap("Content-Type", "application/json", "X-Lyn-Rpc", "1"),
                    "{}".getBytes(StandardCharsets.UTF_8))
                 .assertStatus(400);

                // RPC batch with ValidationError -> 422 entry in batch
                t.rpcBatch(Java8.listOf(Java8.<String, Object>mapOf("fn", "valFail", "args", Java8.listOf("not-email"))))
                 .assertOk()
                 .assertJsonPath("results.0.status", 422);

                // Endpoint with route param + default param + throwing exception
                t.get("/api/item/42").assertOk()
                 .assertJsonPath("id", "42")
                 .assertJsonPath("tag", "std")
                 .assertJsonPath("items.0", "a");
                t.get("/api/item/boom").assertStatus(500);

                // Service-only node without LYN_SERVICE_SECRET -> 503
                cfg.serviceOnly = true;
                LynEnv.unset("LYN_SERVICE_SECRET");
                t.rpc("valFail", "a@b.com").assertStatus(503);
                cfg.serviceOnly = false;

                // LynAppTester.Result assertion failure branches
                LynAppTester.Result rOk = t.get("/api/item/42");
                expectThrows(AssertionError.class, () -> rOk.assertStatus(404), "assertStatus fail");
                expectThrows(AssertionError.class, () -> rOk.assertSee("NEVER_PRESENT"), "assertSee fail");
                expectThrows(AssertionError.class, () -> rOk.assertDontSee("42"), "assertDontSee fail");
                expectThrows(AssertionError.class, () -> rOk.assertHeader("X-Missing", "x"), "assertHeader fail");
                expectThrows(AssertionError.class, () -> rOk.assertJsonPath("id.sub", "x"), "assertJsonPath bad traverse");
                expectThrows(AssertionError.class, () -> rOk.assertJsonPath("id", "wrong"), "assertJsonPath mismatch");

                // DevServer 3-arg ctor, quiet=false on 0.0.0.0, and 204 status over real loopback HTTP
                PrintStream origOut = System.out;
                ByteArrayOutputStream outCap = new ByteArrayOutputStream();
                app.admin();
                DevServer ds3 = new DevServer(app, "127.0.0.1", 0);
                ds3.start();
                ds3.stop();

                DevServer dsLoud = new DevServer(app, "0.0.0.0", 0, false);
                try {
                    System.setOut(new PrintStream(outCap, true, "UTF-8"));
                    dsLoud.start();
                    Java8.HttpResult r204 = Java8.httpRequest("GET", "http://127.0.0.1:" + dsLoud.actualPort() + "/api/nocontent", null, null, 5000);
                    assertEq(204, r204.status, "DevServer 204 response");
                } finally {
                    System.setOut(origOut);
                    dsLoud.stop();
                }
                ok(outCap.toString("UTF-8").contains("WARNING: dev mode is listening on 0.0.0.0"), "DevServer non-loopback warning");

                // SpringBootAdapter.fromDir + app() + ViewHelper.render exception mapping
                SpringBootAdapter sba = SpringBootAdapter.fromDir(projRoot);
                try {
                    ok(sba.app() != null, "SpringBootAdapter.app()");
                    SpringBootAdapter.ViewHelper vh = sba.newViewHelper();
                    expectThrows(IllegalStateException.class, () -> vh.render("CrashPage"), "SpringBootAdapter ViewHelper maps & rethrows");
                } finally {
                    sba.app().project().close();
                }

                // Legacy constructors & accessors on LynProject inner classes
                CompEntry ce = app.project().components().get("CustomPage");
                ok(ce.route() != null && ce.params() != null, "CompEntry.route/params");
                CompEntry ceLegacy = new CompEntry("X", null, null, "", null, "f", 1, null, null, Collections.<Param>emptyList());
                assertEq("X", ceLegacy.name(), "CompEntry 10-arg ctor");
                EndpointRoute erLegacy = new EndpointRoute("/x", null, Collections.<String>emptyList(), Java8.listOf("GET"),
                    "fn", null, null, Collections.<Param>emptyList(), null, null, "f", 1);
                assertEq("fn", erLegacy.name(), "EndpointRoute 12-arg ctor");
                FragmentResult fr = app.project().renderFragment("HomePage", Collections.<String, Object>emptyMap(), null);
                ok(fr.ctx() != null, "FragmentResult.ctx()");
                RenderResult rr = app.project().renderPage(app.project().matchPage("/redir").route(), Collections.<String, String>emptyMap(), "/redir", Collections.<String, String>emptyMap(), null);
                assertEq(301, rr.redirectStatus(), "RenderResult.redirectStatus()");
                ok(rr.ctx() != null, "RenderResult.ctx()");
            } finally {
                app.project().close();
            }

            // 3) Unknown component inside Fragment + broken Java file in src/ (checkAll error branches)
            Path badRoot = tmp.resolve("badfrag");
            Files.createDirectories(badRoot.resolve("ui/pages"));
            Java8.writeString(badRoot.resolve("ui/pages/index.lynj"), "public LynNode P() { return (<><NoSuchComp/></>); }");
            LynProject badProj = new LynProject(new LynConfig(badRoot));
            CheckResult cr1 = badProj.checkAll();
            ok(!cr1.ok() && !cr1.diagnostics().isEmpty(), "unknown component in Fragment reported");
            badProj.close();

            Path badSrc = tmp.resolve("badsrc");
            Files.createDirectories(badSrc.resolve("ui/pages"));
            Files.createDirectories(badSrc.resolve("src"));
            Java8.writeString(badSrc.resolve("ui/pages/index.lynj"), "public LynNode P() { return (<p>ok</p>); }");
            Java8.writeString(badSrc.resolve("src/Broken.java"), "public class Broken { int x = \"bad\"; }");
            LynProject badSrcProj = new LynProject(new LynConfig(badSrc));
            CheckResult cr2 = badSrcProj.checkAll();
            ok(!cr2.ok(), "javac error in non-lynj src/ file reported");
            badSrcProj.close();
        } finally {
            deleteTree(tmp);
        }
    }
}
