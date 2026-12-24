package dev.lyn;

import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;
import dev.lyn.runtime.LynNode;
import dev.lyn.util.Java8;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

import static dev.lyn.TestKit.*;

/** What the server writes for the value of a select and a textarea, and that the page's scripts leave what a visitor typed before them. */
public final class FormFieldsTest {
    private FormFieldsTest() {}

    public static int runAll() throws Exception {
        return run(FormFieldsTest::selects, FormFieldsTest::optionsFromAnywhere, FormFieldsTest::textareas, FormFieldsTest::inAPage, FormFieldsTest::typedBefore);
    }

    private static String served(String markup, String... before) throws Exception {
        String body = get(app("ui/pages/index.lynj", String.join("\n", before) + "\npublic LynNode Home() { return (<main>" + markup + "</main>); }"), "/").body();
        Matcher m = Pattern.compile("(?s)<main>(.*)</main>").matcher(body);
        ok(m.find(), body);
        return m.group(1);
    }

    private static final String AB = "<option value=\"a\">A</option><option value=\"b\">B</option>";
    private static final String B = "<option value=\"a\">A</option><option value=\"b\" selected>B</option>";

    private static void selects() throws Exception {
        String[][] cases = {
            { "<select value={\"b\"}>" + AB + "</select>", "<select>" + B + "</select>" },
            { "<select value=\"b\" name=\"x\">" + AB + "</select>", "<select name=\"x\">" + B + "</select>" },
            { "<select defaultValue={\"b\"}>" + AB + "</select>", "<select>" + B + "</select>" },
            { "<select value={\"c\"}>" + AB + "</select>", "<select>" + AB + "</select>" },
            { "<select value={null}><option value=\"\">None</option>" + AB + "</select>", "<select><option value=\"\" selected>None</option>" + AB + "</select>" },
            { "<select value={2}><option value={1}>1</option><option value={2}>2</option></select>", "<select><option value=\"1\">1</option><option value=\"2\" selected>2</option></select>" },
            { "<select value={true}><option value=\"0\">No</option><option value=\"1\">Yes</option></select>", "<select><option value=\"0\">No</option><option value=\"1\" selected>Yes</option></select>" },
            { "<select value={\"B & C\"}><option>A</option><option> B &amp;\n C </option></select>", null },
            { "<select value={\"b\"}><option value=\"b\">One</option><option value=\"b\">Two</option></select>", "<select><option value=\"b\" selected>One</option><option value=\"b\">Two</option></select>" },
            { "<select value={\"b\"}><option value=\"a\" selected>A</option><option value=\"b\">B</option></select>", "<select>" + B + "</select>" },
            { "<select value={\"b\"}><optgroup label=\"x\"><option value=\"a\">A</option></optgroup><optgroup label=\"b\"><option value=\"b\">B</option></optgroup></select>",
                "<select><optgroup label=\"x\"><option value=\"a\">A</option></optgroup><optgroup label=\"b\"><option value=\"b\" selected>B</option></optgroup></select>" },
            { "<select multiple value={java.util.Arrays.asList(\"a\", \"b\")}>" + AB + "<option>c</option></select>",
                "<select multiple><option value=\"a\" selected>A</option><option value=\"b\" selected>B</option><option>c</option></select>" },
            { "<select multiple value={new int[] { 2, 3 }}><option>1</option><option>2</option><option>3</option></select>", "<select multiple><option>1</option><option selected>2</option><option selected>3</option></select>" },
            { "<select value={\"x\"}></select>", "<select></select>" },
            { "<select>" + AB + "</select>", "<select>" + AB + "</select>" },
            { "<select value={\"b\"} html={\"<option value='a'>A</option><OPTION VALUE=b>B</OPTION>\"}></select>", "<select data-pe-html=\"\"><option value='a'>A</option><OPTION VALUE=b selected>B</OPTION></select>" },
        };
        for (String[] c : cases) {
            String html = served(c[0]);
            if (c[1] != null) eq(c[1], html, c[0]);
            else ok(html.matches("(?s).*<option>A</option><option selected>.*") && html.split("selected", -1).length == 2, c[0] + ": " + html);
        }
    }

    /** From a map, a component, a condition, next to comments and values with a > in them. */
    private static void optionsFromAnywhere() throws Exception {
        String choice = "public LynNode Choice(String of) { return (<option value={of}>{of.toUpperCase()}</option>); }";
        eq("<select>" + B + "</select>", served("<select value={\"b\"}>{java.util.Arrays.asList(\"a\", \"b\").stream().map(o -> <option value={o}>{o.toUpperCase()}</option>).collect(java.util.stream.Collectors.toList())}</select>"), "a list");
        eq("<select>" + B + "</select>", served("<select value={\"b\"}><Choice of=\"a\"/><Choice of=\"b\"/></select>", choice), "a component");
        eq("<select><option value=\"b\" selected>B</option></select>", served("<select value={\"b\"}>{1 > 2 ? <option>x</option> : <option value=\"b\">B</option>}</select>"), "a condition");
        String[][] rendered = {
            { "<!-- <option>b</option> --><option title=\"a > b\" value='b'>B</option>", "<!-- <option>b</option> --><option title=\"a > b\" value='b' selected>B</option>" },
            { "<option><!--pe:t:1-->b<!--/pe:t:1--></option>", "<option selected><!--pe:t:1-->b<!--/pe:t:1--></option>" },
            { "<option><i>b</i></option>", "<option selected><i>b</i></option>" },
            { "<option value=\"&#98;\">x<option value=\"b\">y", "<option value=\"&#98;\" selected>x<option value=\"b\">y" },
            { "<option value=\"&#x62;\"/>", "<option value=\"&#x62;\"/ selected>" },
            { "<option value>b</option><option selected=\"selected\" class=q>b</option>", "<option value>b</option><option class=q selected>b</option>" },
            { "<options>b</options><option", "<options>b</options><option" },
            { "<option value=\"&#9999999;&copy;\">b", "<option value=\"&#9999999;&copy;\">b" },
            { "a < b <!-- open", "a < b <!-- open" },
        };
        java.lang.reflect.Method mark = Class.forName("dev.lyn.runtime.SelectOptions").getDeclaredMethod("mark", String.class, Object.class);
        mark.setAccessible(true);
        for (String[] c : rendered) eq(c[1], mark.invoke(null, c[0], "b"), c[0]);
        StringBuilder many = new StringBuilder();
        for (int i = 0; i < 50_000; i++) many.append("<option value=\"").append(i).append("\" title=\"").append(i % 7).append("\">").append(i).append("</option>");
        ok(String.valueOf(mark.invoke(null, many.toString(), 49_999)).endsWith("<option value=\"49999\" title=\"0\" selected>49999</option>".replace("\"0\"", "\"" + 49_999 % 7 + "\"")), "50,000 options");
        String wide = "<option title=\"" + Java8.repeat("a > 'b' ", 100_000) + "\">b</option>";
        ok(String.valueOf(mark.invoke(null, wide, "b")).endsWith("\" selected>b</option>"), "a long attribute");
    }

    /** The browser leaves out the first line break after the tag, so a text that starts with one gets one more. */
    private static void textareas() throws Exception {
        String[][] cases = {
            { "\"two\\nlines\"", "two\nlines" }, { "\"\\nfirst\"", "\n\nfirst" }, { "\"\\r\\nfirst\"", "\n\r\nfirst" }, { "null", "" }, { "false", "" }, { "true", "1" }, { "0", "0" }, { "2.5", "2.5" },
            { "new StringBuilder(\"\\n</textarea><b>\")", "\n\n&lt;/textarea&gt;&lt;b&gt;" }, { "(<b>x</b>)", "&lt;b&gt;x&lt;/b&gt;" }, { "'\\n'", "\n\n" },
        };
        for (String[] c : cases) {
            eq("<textarea>" + c[1] + "</textarea>", served("<textarea value={" + c[0] + "}>never this</textarea>"), c[0]);
            eq("<textarea rows=\"2\">" + c[1] + "</textarea>", served("<textarea rows=\"2\" defaultValue={" + c[0] + "}></textarea>"), "defaultValue " + c[0]);
        }
    }

    // ---------------------------------------------------------------------------------------------- In a browser

    /** The page as it is served, with its scripts in it. */
    private static String page(LynApp app) {
        LynResponse res = get(app, "/");
        eq(200, res.status, res.body());
        StringBuffer out = new StringBuffer();
        Matcher m = Pattern.compile("<script data-lyn-runtime[^>]* src=\"([^\"]*)\"[^>]*></script>|<script[^>]* src=\"([^\"]*)\"[^>]*data-lyn-runtime[^>]*></script>").matcher(res.body());
        while (m.find()) {
            LynResponse script = get(app, (m.group(1) != null ? m.group(1) : m.group(2)).replace("&amp;", "&"));
            eq(200, script.status, m.group());
            m.appendReplacement(out, Matcher.quoteReplacement("<script>" + script.body().replace("</script", "<\\/script") + "</script>"));
        }
        String page = m.appendTail(out).toString();
        ok(!Pattern.compile("<script[^>]*\\ssrc=").matcher(page).find(), "all of its scripts are in it");
        return page;
    }

    private static boolean jsdom() {
        if (Files.isDirectory(Paths.get("node_modules/jsdom"))) return true;
        ok(System.getenv("CI") == null, "CI has jsdom (npm ci --ignore-scripts)");
        System.err.println("[FormFieldsTest] without jsdom: npm ci --ignore-scripts");
        return false;
    }

    private static void node(String script, Path page, String name) throws Exception {
        Process p = new ProcessBuilder("node", "test/pages/" + script, page.toString(), name).redirectErrorStream(true).start();
        p.getOutputStream().close();
        String said = new String(Java8.readAllBytes(p.getInputStream()), StandardCharsets.UTF_8).trim();
        p.waitFor();
        eq(name + ": ok", said, script);
    }

    private static final String FORM = String.join("\n",
        "import java.util.*;",
        "public LynNode Home() {",
        "    String pick = state(\"b\");",
        "    String note = state(\"\\nfirst\");",
        "    List<Integer> rows = state(Arrays.asList(1, 2));",
        "    int n = state(0);",
        "    return (<main>",
        "        <select id=\"alone\" value={\"b\"}><option value=\"a\">A</option><option value=\"b\">B</option></select>",
        "        <select id=\"pick\" value={pick} onChange={e -> { pick = e.target.value; }}><option value=\"a\">A</option><option value=\"b\">B</option></select>",
        "        <textarea id=\"note\" value={note}></textarea>",
        "        <div>{n >= 0 ? <p><select id=\"in\" value={pick}><option value=\"a\">A</option><option value=\"b\">B</option></select><textarea id=\"filled\" value={note}></textarea></p> : null}</div>",
        "        <ul>{map(rows, r -> <li key={r}><b>{n}</b><textarea id={\"row-\" + r} value={note}></textarea></li>)}</ul>",
        "        <button id=\"more\" onClick={() -> { n++; }}>{n}</button>",
        "        <button id=\"a\" onClick={() -> { pick = \"a\"; note = \"new\"; }}>a</button>",
        "    </main>);",
        "}");

    private static void inAPage() throws Exception {
        String html = page(app("ui/pages/index.lynj", FORM));
        has(html, "<select id=\"alone\"><option value=\"a\">A</option><option value=\"b\" selected>B</option></select>", "the server marks the option");
        ok(!Pattern.compile("<select[^>]* value=").matcher(html).find(), "and writes no attribute that HTML doesn't have");
        if (!jsdom()) return;
        Path file = folder().resolve("page.html");
        Java8.writeString(file, html);
        for (String name : new String[] { "served", "untouched", "typed", "changed" }) node("form-fields.js", file, name);
    }

    private static final String FIELDS = String.join("\n",
        "<input id=\"{in}-text\" value={text} onInput={ev -> { text = ev.target.value; }}/>",
        "<input id=\"{in}-search\" type=\"search\" value={text}/>",
        "<input id=\"{in}-email\" type=\"email\" value={mail}/>",
        "<input id=\"{in}-number\" type=\"number\" value={num} onInput={ev -> { num = Integer.parseInt(ev.target.value); }}/>",
        "<input id=\"{in}-range\" type=\"range\" value={num}/>",
        "<input id=\"{in}-date\" type=\"date\" value={day}/>",
        "<input id=\"{in}-null\" value={none}/>",
        "<input id=\"{in}-false\" value={no}/>",
        "<input id=\"{in}-zero\" value={zero}/>",
        "<input id=\"{in}-true\" value={yes}/>",
        "<input id=\"{in}-free\" type=\"range\"/>",
        "<input id=\"{in}-hidden\" type=\"hidden\" value={text}/>",
        "<input id=\"{in}-file\" type=\"file\"/>",
        "<input id=\"{in}-on\" type=\"checkbox\" value={text} checked={yes} onChange={ev -> { yes = ev.target.checked; }}/>",
        "<input id=\"{in}-off\" type=\"checkbox\" value={none} checked={no}/>",
        "<input id=\"{in}-left\" type=\"checkbox\" checked={yes}/>",
        "<input id=\"{in}-alone\" type=\"radio\" value={none} checked={yes}/>",
        "<input id=\"{in}-a\" type=\"radio\" name=\"{in}\" value=\"a\" checked={pick.equals(\"a\")}/>",
        "<input id=\"{in}-b\" type=\"radio\" name=\"{in}\" value=\"b\" checked={pick.equals(\"b\")}/>",
        "<input id=\"{in}-c\" type=\"radio\" name=\"{in}\" value=\"c\" checked={pick.equals(\"c\")}/>");

    private static final String PAGE = String.join("\n",
        "import java.util.*;",
        "public LynNode Home() {",
        "    int n = state(0);",
        "    List<Integer> rows = state(Arrays.asList(1, 2, 3));",
        "    boolean open = state(true);",
        "    String text = state(\"saved\");",
        "    String mail = state(\"saved@example.com\");",
        "    int num = state(5);",
        "    String day = state(\"2026-01-02\");",
        "    String none = state(null);",
        "    boolean no = state(false);",
        "    int zero = state(0);",
        "    boolean yes = state(true);",
        "    String pick = state(\"a\");",
        "    return (<form>",
        "        <p id=\"n\">{n}</p>",
        "        <div>{open ? <section>{n}{KEEP}<input id=\"both-keep\" type=\"radio\" name=\"both\" checked={pick.equals(\"b\")}/></section> : null}</div>",
        "        <div>{open ? <section><b>x</b><i>{n}</i>{n >= 0 ? <u>{COPY}<input id=\"both-copy\" type=\"radio\" name=\"both\" checked={pick.equals(\"a\")}/></u> : null}</section> : null}</div>",
        "        <ul>{map(rows, r -> <li key={r}><b>{n}</b>{r > 0 ? <u><input id={\"row-\" + r} type=\"radio\" name=\"row\" checked={r == zero + 1}/></u> : null}</li>)}</ul>",
        "    </form>);",
        "}");

    private static void typedBefore() throws Exception {
        String html = page(app("ui/pages/index.lynj", PAGE.replace("{KEEP}", FIELDS.replace("{in}", "keep")).replace("{COPY}", FIELDS.replace("{in}", "copy"))));
        has(html, "<input id=\"keep-text\" value=\"saved\"", "the server fills the inputs in");
        if (!jsdom()) return;
        Path file = folder().resolve("page.html");
        Java8.writeString(file, html);
        for (String name : new String[] { "untouched", "typed", "reported", "chosen", "anotherState", "anotherChoice", "chosenFile" }) node("typed-before.js", file, name);
    }
}
