package dev.lyn;

import dev.lyn.LynErrors.CompileError;
import dev.lyn.compiler.*;
import dev.lyn.compiler.Analyzer.*;
import dev.lyn.compiler.FileCompiler.CompiledFile;
import dev.lyn.compiler.JavaEmitter.EmitResult;
import dev.lyn.compiler.JsxAst.*;
import dev.lyn.util.Java8;

import java.util.*;

/**
 * Comprehensive coverage tests for the .lynj compiler pipeline:
 * JsxParser, JsxAst, Analyzer, JavaEmitter, JavaToJs, JsEmitter, and FileCompiler.
 */
public final class CompilerCoverageTest {
    private static int assertions = 0;

    private CompilerCoverageTest() {}

    public static int runAll() throws Exception {
        assertions = 0;
        testJsxParserAndAst();
        testAnalyzerEdgeCases();
        testJavaEmitterAndTypes();
        testJavaToJsAndJsEmitter();
        testDirectNodeFallbacks();
        return assertions;
    }

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError("CompilerCoverageTest failed: " + msg);
    }

    private static void eq(Object expected, Object actual, String msg) {
        assertions++;
        if (!Objects.equals(expected, actual)) {
            throw new AssertionError(msg + " — expected <" + expected + "> but got <" + actual + ">");
        }
    }

    private static void expectThrows(Class<? extends Throwable> exType, Runnable fn, String msg) {
        assertions++;
        try {
            fn.run();
        } catch (Throwable t) {
            if (exType.isInstance(t)) return;
            throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but got " + t.getClass().getName() + ": " + t.getMessage(), t);
        }
        throw new AssertionError(msg + " — expected " + exType.getSimpleName() + " but nothing was thrown");
    }

    private static void testJsxParserAndAst() {
        // Text blocks with escaped quotes, fragments, boolean attrs, comments inside JSX expr braces
        String src = String.join("\n",
            "public String tb() { return \"\"\"\nhello \\\"world\\\"\n\"\"\"; }",
            "public LynNode FragView() {",
            "    return (<><input disabled /><span title=\"ok\">{/* blk */ 1 + 2 // line\n}</span></>);",
            "}"
        );
        JsxParser parser = new JsxParser(src, "FragView.lynj");
        JsxParser.ParseResult pr = parser.parse();
        ok(pr.nodes().size() == 1, "one root fragment");
        ok(pr.nodes().get(0) instanceof Fragment, "root is Fragment");
        Fragment frag = (Fragment) pr.nodes().get(0);
        ok(frag.line() > 0, "Fragment.line()");
        eq(2, frag.children().size(), "Fragment has 2 children");
        Element inp = (Element) frag.children().get(0);
        ok(inp.line() > 0, "Element.line()");
        eq("bool", inp.attrs().get(0).kind(), "boolean attr kind");
        Element span = (Element) frag.children().get(1);
        Expr expr = (Expr) span.children().get(0);
        ok(expr.line() > 0, "Expr.line()");

        // findMatchingBrace returning -1 on unclosed
        JsxParser pUnclosed = new JsxParser("{ a // cmt\n /* blk */ ", "u.lynj");
        eq(-1, pUnclosed.findMatchingBrace(0, 22), "findMatchingBrace unclosed returns -1");

        // Error cases in JsxParser
        expectThrows(CompileError.class, () -> new JsxParser("return (<div a=123 />);", "e1.lynj").parse(), "unquoted attr throws");
        expectThrows(CompileError.class, () -> new JsxParser("return (<div>unclosed);", "e2.lynj").parse(), "unclosed tag throws");
    }

    private static void testAnalyzerEdgeCases() {
        // Imports, throws clause, context(), 1-arg live(), @Permission positional, @Admin fields/autoLoad/options, untyped param, Javadoc only @tags
        String src = String.join("\n",
            "import java.math.BigDecimal;",
            "/**",
            " * @param x something",
            " */",
            "@Permission(\"docs.read\")",
            "@Admin(group = \"Ops\", type = Admin.CUSTOM, autoLoad = true, fields = {",
            "    @Field(name = \"flag\", type = \"checkbox\", defaultValue = true, required = true),",
            "    @Field(name = \"flagOff\", type = \"checkbox\", defaultValue = false, required = false),",
            "    @Field(name = \"note\", type = \"textarea\", defaultValue = \"abc\", rows = 4, options = {\"a=Alpha\", \"b\"}),",
            "    @Field(name = \"badRows\", type = \"textarea\", rows = \"nan\")",
            "})",
            "public String loadDocs(String x) throws java.io.IOException { return x; }",
            "@Admin(group = \"Ops\", type = Admin.TABLE, autoLoad = false)",
            "public String altAdmin() { return \"ok\"; }",
            "public LynNode FullComp(rawProp) {",
            "    // comment in body",
            "    /* block comment */",
            "    var theme = context(\"theme\", \"dark\");",
            "    var live1 = live(loadDocs(\"hi\"));",
            "    var liveLit = live(\"ch_lit\", 42);",
            "    var p = Page.path;",
            "    return (<><button onClick={() -> loadDocs(\"go\")}>{theme}{live1}{liveLit}{p}</button></>);",
            "}"
        );
        Analysis an = new Analyzer(src, "FullComp.lynj").analyze();
        eq(1, an.imports().size(), "imports parsed");
        ok(an.javaSource().contains("loadDocs"), "Analysis.javaSource()");
        eq(2, an.functions().size(), "2 functions");
        eq("", an.functions().get(0).docSummary, "Javadoc with only @param returns empty summary");
        eq("docs.read", an.functions().get(0).permissions.get(0).key(), "positional @Permission");
        eq(Boolean.TRUE, an.functions().get(0).admin.autoLoad, "@Admin autoLoad=true");
        eq(Boolean.FALSE, an.functions().get(1).admin.autoLoad, "@Admin autoLoad=false");
        eq(Admin.CUSTOM, an.functions().get(0).admin.type, "@Admin type=CUSTOM");
        eq(4, an.functions().get(0).admin.fields.get("note").get("rows"), "@Field rows int");

        // Unknown @Admin type hits resolveAdminTypeExpr fallback + CompileError wrap
        expectThrows(CompileError.class, () -> new Analyzer("@Admin(type = UNKNOWN_TYPE)\npublic String x() { return \"\"; }", "badt.lynj").analyze(), "invalid @Admin type throws CompileError");

        CompDef comp = an.components().get(0);
        eq("Object", comp.params.get(0).type(), "untyped param defaults to Object");
        eq(1, comp.contextVars.size(), "contextVar parsed");
        eq("theme", comp.contextVars.get(0).name(), "ContextVar.name()");
        eq("\"theme\"", comp.contextVars.get(0).keyCode(), "ContextVar.keyCode()");
        eq("\"dark\"", comp.contextVars.get(0).defaultCode(), "ContextVar.defaultCode()");
        eq(2, comp.liveVars.size(), "2 liveVars");
        eq(null, comp.liveVars.get(0).channelCode(), "1-arg live channelCode null");

        // Invalid @Permission("") -> CompileError
        expectThrows(CompileError.class, () -> new Analyzer("@Permission(\"\")\npublic String bad() { return \"\"; }", "bad.lynj").analyze(), "empty @Permission throws CompileError");
        // Empty context() -> CompileError
        expectThrows(CompileError.class, () -> new Analyzer("public LynNode C() { var x = context(); return (<div/>); }", "c.lynj").analyze(), "empty context() throws");

        // Utility methods in Analyzer with comments and unterminated statements
        eq(-1, Analyzer.findMatchingDelim("( // cmt\n /* blk */ ", 0, '(', ')'), "findMatchingDelim unclosed");
        int[] next = new int[1];
        String st = Analyzer.readStatement("int x = 1 // c\n /* b */ + 2", 0, next);
        ok(st.contains("+ 2"), "readStatement without trailing semicolon + comments");

        // findTopLevelChar with escaped quotes via @Permission with escaped quote
        Analysis escAn = new Analyzer("@Permission(key = \"a\\\"b\", label = \"L\")\npublic String f() { return \"\"; }", "esc.lynj").analyze();
        ok(escAn.functions().get(0).permissions.get(0).key().contains("b"), "escaped quote in annotation");

        // 8-arg CompDef and FnDef legacy constructors + StateVar.initCode()
        StateVar sv = new StateVar("n", "1");
        eq("1", sv.initCode(), "StateVar.initCode()");
        CompDef legacyC = new CompDef("C", Collections.<Param>emptyList(), "", Collections.<String>emptyList(), 1, null, null, null);
        eq("C", legacyC.name, "8-arg CompDef");
        FnDef legacyF = new FnDef("void", "f", Collections.<Param>emptyList(), "", 1, null, null, null);
        eq("f", legacyF.name, "8-arg FnDef");
    }

    private static void testJavaEmitterAndTypes() {
        // Static + Interactive components covering:
        // - imports, context(), 1-arg live(), non-RPC live(), var type inference (long, double, List, Map, int, String, Object)
        // - Fragment root (triggers !plan.rootTagged wrapper), static & interactive Fragment, html="..." / html={expr}
        // - permission={expr} on static Element, interactive Element, and Component
        // - boolean attr on static & interactive Element, Component with children (static & interactive)
        // - jsxReactive & jsxHasEvents on Component & Fragment inside conditional JSX blocks
        String src = String.join("\n",
            "import java.math.BigDecimal;",
            "public String rpcGo(String s) { return s; }",
            "public LynNode StaticAll(String permKey, String rawStr) {",
            "    var big = 10L;",
            "    var dbl = 2.5;",
            "    var lst = listOf(1, 2);",
            "    var mp = mapOf(\"a\", 1);",
            "    var cnt = size(lst);",
            "    var txt = upper(\"hi\");",
            "    var obj = BigDecimal.ONE;",
            "    return (<>",
            "        <div permission={permKey} html={rawStr} disabled />",
            "        <div html=\"<b>raw</b>\" />",
            "        <ChildBox permission={permKey} flag><span>child {big}{dbl}{cnt}{txt}{obj}{mp}</span></ChildBox>",
            "    </>);",
            "}",
            "public LynNode InterFrag(String permKey, String rawStr) {",
            "    var n = state(0);",
            "    var theme = context(\"theme\", \"light\");",
            "    var feed = live(\"ch\", 99);",
            "    var cb = call((x) -> rpcGo(x));",
            "    var cbSync = call((x) -> x);",
            "    var curPath = Page.path;",
            "    Page.redirect(\"/next\");",
            "    return (<>",
            "        <div permission={permKey} html={rawStr} disabled />",
            "        <div html=\"<i>x</i>\" />",
            "        <ChildBox permission={permKey} flag onClick={() -> { n = n + 1; }}><span>{n}{theme}{feed}</span></ChildBox>",
            "        {n > 0 ? <div title={n}><span>in-div</span></div> : <><span onClick={() -> { n = 0; }}>frag-ev</span></>}",
            "        {n == 0 ? <><span title={n}>frag-react</span></> : <div onClick={() -> { n = 2; }} />}",
            "        <button onClick={() -> cb.run(\"a\")}>{cb.data}{cbSync.status}{Page.path}</button>",
            "    </>);",
            "}"
        );

        CompiledFile cf = FileCompiler.compileSource(src, "EmitAll.lynj", "T_EmitAll");
        String java = cf.javaCode();
        ok(java.contains("import java.math.BigDecimal;"), "JavaEmitter emits imports");
        ok(java.contains("long big = 10L;"), "infer long");
        ok(java.contains("double dbl = 2.5;"), "infer double");
        ok(java.contains("List<Object> lst = listOf(1, 2);"), "infer List");
        ok(java.contains("Map<String, Object> mp = mapOf(\"a\", 1);"), "infer Map");
        ok(java.contains("int cnt = size(lst);"), "infer int");
        ok(java.contains("String txt = upper(\"hi\");"), "infer String");
        ok(java.contains("Object obj = BigDecimal.ONE;"), "infer Object");
        ok(java.contains("_contextGet(\"theme\", \"light\", "), "JavaEmitter _contextGet");
        ok(java.contains("data-pe-comp=\\\"InterFrag\\\""), "untagged Fragment root gets wrapper div");
        ok(java.replaceAll("\\s+", "").contains("isAllowed(str(permKey))"), "permission={expr} emitted");
        ok(java.replaceAll("\\s+", "").contains("str(rawStr)"), "html={expr} emitted");

        String js = cf.jsComponents().get("InterFrag");
        ok(js.contains("context: { \"theme\": \"theme\" }"), "JsEmitter emits context");
        ok(js.contains("nav: true"), "JsEmitter emits nav: true for Page.path");
        ok(js.contains("fn: async (s, p, x)"), "JsEmitter emits callback call()");
        ok(cf.meta().get("InterFrag").modules().contains("context"), "context module recorded");
        ok(cf.meta().get("InterFrag").modules().contains("nav"), "nav module recorded");

        // 3-arg EmitResult constructor + className()
        EmitResult er3 = new EmitResult("Cls", "code", Collections.<String, JavaEmitter.BindingPlan>emptyMap());
        eq("Cls", er3.className(), "EmitResult.className()");
    }

    private static void testJavaToJsAndJsEmitter() {
        String src = String.join("\n",
            "public String srvPing(Object x) { return str(x); }",
            "public LynNode TranspileAll(String permVar, List<Object> xs, String a) {",
            "    var n = state(1);",
            "    return (<div",
            "        onMount={el -> el.focus()}",
            "        onClick={e -> {",
            "            if (n == 1) { n = 2; } else if (n == 2) { n = 3; } else { n = 0; }",
            "            if (n > 0) n = n + 1;",
            "            try { srvPing(n); }",
            "            var l1 = List.of(1, 2);",
            "            var l2 = Arrays.asList(3, 4);",
            "            var m1 = Map.of(\"k\", \"v\");",
            "            var ok1 = Permissions.allowed(\"x\");",
            "            var s1 = String.valueOf(n);",
            "            var p1 = Page.path();",
            "            Page.title(s1);",
            "            Page.head(m1);",
            "            Page.redirect(\"/go\");",
            "            var sz = xs.size();",
            "            var em = xs.isEmpty();",
            "            var g0 = xs.get(0);",
            "            var eq1 = a.equals(\"hi\");",
            "            var arr = new String[0];",
            "            var mapped = map(l1, item -> { var doubled = item; return doubled; });",
            "            var c = customFn(sz, em, g0, eq1, p1, ok1, l2, arr, mapped);",
            "            return c;",
            "        }}",
            "    >",
            "        <button onClick={e -> n = n + 1}>expr-lambda</button>",
            "        {n > 0 ? <><span permission={permVar} disabled>hi</span><b>k</b></> : <i>{n}</i>}",
            "        {n == 1 ? <span>{1}</span> : null}",
            "    </div>);",
            "}"
        );
        CompiledFile cf = FileCompiler.compileSource(src, "TranspileAll.lynj", "T_TranspileAll");
        String js = cf.jsComponents().get("TranspileAll");
        ok(js.contains("else if (__pe.jv.truthy("), "else if emitted");
        ok(js.contains("try { await __lyn.callServer(\"srvPing\""), "try without catch emitted");
        ok(js.contains("[1, 2]") && js.contains("[3, 4]"), "List.of & Arrays.asList emitted");
        ok(js.contains("({\"k\": \"v\"})"), "Map.of emitted");
        ok(js.contains("__pe.jv.is_allowed(\"x\")"), "Permissions.allowed emitted");
        ok(js.contains("__pe.jv.str("), "String.valueOf emitted");
        ok(js.contains("location.pathname"), "Page.path() emitted");
        ok(js.contains("document.title ="), "Page.title emitted");
        ok(js.contains("__lyn.head("), "Page.head emitted");
        ok(js.contains("__lyn.navigate(\"/go\", { replace: true, sameOrigin: true })"), "Page.redirect emitted (same-origin only)");
        ok(js.contains("__pe.jv.size(") && js.contains("__pe.jv.isEmpty(") && js.contains("__pe.jv.get(") && js.contains("__pe.jv.eq("), "collection/equals methods emitted");
        ok(js.contains("__pe.frag("), "Fragment vnode emitted");
        // A component in markup the browser renders is a compile error at its line: Lyn Java renders components on the
        // server only, and never emits JavaScript that can't run
        try {
            FileCompiler.compileSource(String.join("\n",
                "public LynNode Widget(String title) { return (<b>{title}</b>); }",
                "public LynNode InCondition() {",
                "    int n = state(0);",
                "    return (<div><button onClick={() -> { n = n + 1; }}>+</button>",
                "        {n > 0 ? <Widget title=\"t\" /> : null}</div>);",
                "}"), "InCondition.lynj", "T_InCondition");
            ok(false, "a component in markup the browser renders compiles");
        } catch (CompileError e) {
            ok(e.getMessage().contains("<Widget>") && e.getMessage().contains("server only"), "the error names the component: " + e.getMessage());
            ok(e.line == 5 && e.getMessage().startsWith("InCondition.lynj:5:"), "at its line: " + e.getMessage());
        }
        // A function this file doesn't define is another file's server function (compiled alone, the file can't tell)
        ok(js.contains("await __lyn.callServer(\"customFn\", ["), "custom function call emitted as a server call");

        // HandlerOut.isAsync() & inline __lyn_jsx__(0) inside transpileTokens (non-standalone)
        List<JsxNode> nodes = Java8.<JsxNode>listOf(new Text("hello"));
        JavaToJs j2j = new JavaToJs(nodes, Java8.setOf("n"), Collections.<String, String>emptyMap(),
            Collections.<String>emptySet(), Collections.<String, Integer>emptyMap(), Java8.setOf("srv"));
        JavaToJs.HandlerOut ho = j2j.emitHandler("() -> { srv(); }", "e");
        ok(ho.isAsync(), "HandlerOut.isAsync() true");
        JavaToJs.HandlerOut multiHo = j2j.emitHandler("(int empId, String deptId, int p) -> { n = empId + p; }", "e");
        ok(multiHo.code().contains("(s, p, empId, deptId, __hp_p) =>"), "multi-param handler preserves all params and aliases reserved p");
        String lamShadow = j2j.emitExpr("map(items, p -> __lyn_jsx__(0))");
        ok(lamShadow.contains("(__lv_p) =>"), "lambda param named p aliased to __lv_p to avoid shadowing handler (s, p, e)");
        String inlineJsx = j2j.emitExpr("1 + __lyn_jsx__(0)");
        ok(inlineJsx.contains("\"hello\""), "inline __lyn_jsx__ in transpileTokens");

        // Unknown JsxNode -> emitJsxVnode returns "null"
        JsxNode customNode = new JsxNode() {};
        eq("null", j2j.emitJsxVnode(customNode), "unknown JsxNode -> null");

        // JsEmitter unsupportedAt fallback when rawSource doesn't contain needle
        Analysis fakeAn = new Analysis("fake.lynj", "no needle here", "", Collections.<JsxNode>emptyList(),
            Collections.<String>emptyList(), Collections.<String>emptyList(),
            Java8.listOf(new CompDef("Bad", Collections.<Param>emptyList(), "", Collections.<String>emptyList(), 3, null, null, null)),
            Collections.<FnDef>emptyList());
        fakeAn.components().get(0).isInteractive = true;
        JavaEmitter.BindingPlan bp = new JavaEmitter.BindingPlan(fakeAn.components().get(0));
        bp.events.add(new JavaEmitter.EventBind(1, "click", "() -> { new java.math.BigDecimal(\"1\"); }"));
        Map<String, JavaEmitter.BindingPlan> planMap = new LinkedHashMap<>();
        planMap.put("Bad", bp);
        expectThrows(CompileError.class, () -> new JsEmitter(fakeAn, planMap).emit(), "unsupportedAt fallback line");
    }

    private static void testDirectNodeFallbacks() {
        // Exercise unknown JsxNode fallback in JavaEmitter (static and interactive)
        JsxNode unknown = new JsxNode() {};
        List<JsxNode> nodes = Java8.<JsxNode>listOf(unknown);
        CompDef staticComp = new CompDef("S", Collections.<Param>emptyList(), "", Java8.listOf("return __lyn_jsx__(0);"), 1, null, null, null);
        CompDef interComp = new CompDef("I", Collections.<Param>emptyList(), "", Java8.listOf("return __lyn_jsx__(0);"), 2, null, null, null);
        interComp.isInteractive = true;
        Analysis an = new Analysis("u.lynj", "", "", nodes, Collections.<String>emptyList(),
            Collections.<String>emptyList(), Java8.listOf(staticComp, interComp), Collections.<FnDef>emptyList());
        EmitResult er = new JavaEmitter(an, "T_UnknownNode").emit();
        ok(er.javaCode().contains("rawHtml(\"\")"), "unknown JsxNode falls back to rawHtml(\"\")");
    }
}
