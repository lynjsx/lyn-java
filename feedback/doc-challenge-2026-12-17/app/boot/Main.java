import dev.lyn.http.DevServer;
import dev.lyn.http.LynApp;
import java.nio.file.Paths;
import java.util.Map;

/** Programmatic boot (docs/getting-started.md "Booting Programmatically from Java"): adds the session middleware. */
public class Main {
    public static void main(String[] args) throws Exception {
        String dir = args.length > 0 ? args[0] : ".";
        int port = args.length > 1 ? Integer.parseInt(args[1]) : 9212;
        LynApp app = LynApp.fromDir(Paths.get(dir));
        app.use(LynApp.sessionMiddleware("lyn_session"));
        app.project().serverRegistry().setAuthChecker((user, ability) -> {
            if (user == null) return false;
            Object role = ((Map<?, ?>) user).get("role");
            if (role == null) return false;
            if (ability == null) return true;
            return ability.equals(role);
        });
        app.project().liveHub().allow("counter", "room:*", "wizard");
        new DevServer(app, "127.0.0.1", port, false).start();
    }
}
