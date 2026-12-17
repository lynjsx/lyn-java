package dev.lyn.compiled;

import dev.lyn.http.LynApp;
import dev.lyn.http.LynResponse;

/** Run by every LynApp for this project (lynj serve included): see docs/getting-started.md, "App setup". */
public final class AppSetup {
    private AppSetup() {}

    public static void configure(LynApp app) {
        app.use((req, next) -> {
            LynResponse res = next.apply(req);
            res.headers.put("X-App-Setup", "ran");
            return res;
        });
    }
}
