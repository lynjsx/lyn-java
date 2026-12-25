package dev.lyn;

import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import dev.lyn.runtime.Page;
import dev.lyn.testing.LynAppTester;
import dev.lyn.util.Java8;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;

/**
 * What the server refuses isn't sent, also when the condition is in the markup and state decides the rest of it
 * (docs/components.md, "Branches for some visitors only"): {@code {may && n < 2 ? secret : "no"}}.
 *
 * <p>Each component of test/fixtures/refused is rendered for a guest, whose page has nothing of the secret, and for an
 * admin; test/node_refused_test.mjs clicks through each and compares it with what the server renders for that state.
 */
public final class RefusedValuesTest {
    private static int assertions = 0;

    private static void ok(boolean cond, String msg) {
        assertions++;
        if (!cond) throw new AssertionError(msg);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("RefusedValuesTest: " + runAll() + " assertions");
    }

    public static int runAll() throws Exception {
        assertions = 0;
        LynApp app = LynApp.fromDir(Paths.get("test/fixtures/refused").toAbsolutePath());
        Permissions.resolveUsing(ctx -> "admin".equals(Page.query("role")) ? Arrays.asList("see") : Collections.<String>emptyList());
        DevServer srv = null;
        try {
            List<String> forms = new ArrayList<>();
            Matcher m = Pattern.compile("LynNode (\\w+)\\(").matcher(new String(Files.readAllBytes(Paths.get("test/fixtures/refused/ui/components/forms.lynj")), StandardCharsets.UTF_8));
            while (m.find()) forms.add(m.group(1));
            LynAppTester t = new LynAppTester(app);
            List<String> wrong = new ArrayList<>();
            for (String c : forms) {
                for (int n = 0; n < 4; n++) {
                    String guest = t.get("/?c=" + c + "&role=guest&n=" + n).assertOk().body();
                    int at = guest.indexOf("TOPSECRET");
                    if (at >= 0) wrong.add(c + ": a guest's page has the secret (n = " + n + "): " + guest.substring(Math.max(0, at - 160), at + 20));
                    assertions++;
                }
                String admin = t.get("/?c=" + c + "&role=admin&n=0").assertOk().body();
                if (!admin.contains("TOPSECRET")) wrong.add(c + ": an admin's page has it");
                assertions++;
            }
            srv = new DevServer(app, "127.0.0.1", 0, true).start();
            Process proc = new ProcessBuilder("node", Paths.get("test/node_refused_test.mjs").toAbsolutePath().toString(), srv.baseUrl(), String.join(",", forms))
                .redirectErrorStream(true).start();
            String output = new String(Java8.readAllBytes(proc.getInputStream()), StandardCharsets.UTF_8);
            if (proc.waitFor() != 0 || !output.contains("NODE REFUSED VALUES PASSED!")) wrong.add("in the browser:\n" + output);
            ok(wrong.isEmpty(), wrong.size() + " wrong\n" + String.join("\n", wrong));
        } finally {
            Permissions.resolveUsing(null);
            if (srv != null) srv.stop();
            app.project().close();
        }
        return assertions;
    }
}
