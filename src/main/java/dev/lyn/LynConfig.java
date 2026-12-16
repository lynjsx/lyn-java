package dev.lyn;

import dev.lyn.env.LynEnv;
import dev.lyn.json.LynJson;
import dev.lyn.util.Java8;

import java.nio.file.*;
import java.util.*;

public final class LynConfig {
    public static final String VERSION = "0.1.0";

    public Path root;
    public Path uiDir;
    public Path publicDir;
    public Path cacheDir;
    public String navigation = "spa";
    public boolean dev = true;
    public boolean studio = true;
    public String rpcPath = "/_lyn/rpc";
    public String livePath = "/_lyn/live";
    public String title = "Lyn Java App";
    public String host = "127.0.0.1";
    public int port = 8084;
    /** Maximum accepted request body in bytes (413 above it). */
    public long maxBodyBytes = 10L * 1024 * 1024;
    /** Serve Lyn Studio to non-loopback clients (dev only). Off by default. */
    public boolean studioRemote = false;
    /** Cross-site request protection for RPC and unsafe endpoint methods. */
    public boolean csrf = true;
    /** Where anonymous users are redirected for @Auth pages (null: respond 401). */
    public String loginPath = null;
    /** Extra Host names Studio answers to besides localhost/127.x/[::1] (e.g. a dev container name). */
    public List<String> studioHosts = new ArrayList<>();
    /** Service-only node: every RPC must carry a valid X-Lyn-Service-Sig-V2 (see LynService). */
    public boolean serviceOnly = false;

    private static volatile boolean forcedProduction = false;

    /** Marks this process as production (lynj serve --prod): no dev secret, no dev mode defaults. */
    public static void markProduction() { forcedProduction = true; }

    public LynConfig(Path root) {
        this.root = root.toAbsolutePath().normalize();
        this.uiDir = this.root.resolve("ui");
        this.publicDir = this.root.resolve("public");
        this.cacheDir = this.root.resolve(".lyn-cache");
        if (isProductionEnv()) {
            this.dev = false;
            this.studio = false;
        }
    }

    /** True when LYN_ENV or APP_ENV (process environment or a loaded .env) is "production"/"prod", or after markProduction(). */
    public static boolean isProductionEnv() {
        if (forcedProduction) return true;
        for (String key : new String[] { "LYN_ENV", "APP_ENV" }) {
            String v = LynEnv.get(key);
            if (v != null && (v.trim().equalsIgnoreCase("production") || v.trim().equalsIgnoreCase("prod"))) return true;
        }
        return false;
    }

    /** Studio is only ever served in dev mode with studio enabled. */
    public boolean studioEnabled() { return dev && studio; }

    public LynConfig(Path root, Path uiDir, Path publicDir, Path cacheDir,
                     String title, String navigation, String rpcPath, String livePath,
                     boolean dev, boolean studio) {
        this.root = root.toAbsolutePath().normalize();
        this.uiDir = norm(uiDir, this.root, "ui");
        this.publicDir = norm(publicDir, this.root, "public");
        this.cacheDir = norm(cacheDir, this.root, ".lyn-cache");
        this.title = title;
        this.navigation = navigation;
        this.rpcPath = rpcPath;
        this.livePath = livePath;
        this.dev = dev;
        this.studio = studio;
    }

    private static Path norm(Path p, Path root, String def) {
        Path use = p != null ? p : root.resolve(def);
        return (use.isAbsolute() ? use : root.resolve(use)).toAbsolutePath().normalize();
    }

    public static LynConfig load(Path dir) {
        LynConfig cfg = new LynConfig(dir);
        Path jsonPath = cfg.root.resolve("lyn.json");
        if (Files.isRegularFile(jsonPath)) {
            try {
                Map<String, Object> m = LynJson.parseObject(Java8.readString(jsonPath));
                if (m.get("title") instanceof String) cfg.title = (String) m.get("title");
                if (m.get("navigation") instanceof String) cfg.navigation = (String) m.get("navigation");
                if (m.get("dev") instanceof Boolean) cfg.dev = (Boolean) m.get("dev");
                if (m.get("studio") instanceof Boolean) cfg.studio = (Boolean) m.get("studio");
                if (m.get("rpc_path") instanceof String) cfg.rpcPath = (String) m.get("rpc_path");
                if (m.get("rpcPath") instanceof String) cfg.rpcPath = (String) m.get("rpcPath");
                if (m.get("live_path") instanceof String) cfg.livePath = (String) m.get("live_path");
                if (m.get("livePath") instanceof String) cfg.livePath = (String) m.get("livePath");
                if (m.get("host") instanceof String) cfg.host = (String) m.get("host");
                if (m.get("port") instanceof Number) cfg.port = ((Number) m.get("port")).intValue();
                if (m.get("ui") instanceof String) cfg.uiDir = cfg.root.resolve((String) m.get("ui")).normalize();
                if (m.get("uiDir") instanceof String) cfg.uiDir = cfg.root.resolve((String) m.get("uiDir")).normalize();
                if (m.get("public") instanceof String) cfg.publicDir = cfg.root.resolve((String) m.get("public")).normalize();
                if (m.get("publicDir") instanceof String) cfg.publicDir = cfg.root.resolve((String) m.get("publicDir")).normalize();
                if (m.get("cache") instanceof String) cfg.cacheDir = cfg.root.resolve((String) m.get("cache")).normalize();
                if (m.get("cacheDir") instanceof String) cfg.cacheDir = cfg.root.resolve((String) m.get("cacheDir")).normalize();
                if (m.get("max_body_bytes") instanceof Number) cfg.maxBodyBytes = ((Number) m.get("max_body_bytes")).longValue();
                if (m.get("maxBodyBytes") instanceof Number) cfg.maxBodyBytes = ((Number) m.get("maxBodyBytes")).longValue();
                if (m.get("studio_remote") instanceof Boolean) cfg.studioRemote = (Boolean) m.get("studio_remote");
                if (m.get("studioRemote") instanceof Boolean) cfg.studioRemote = (Boolean) m.get("studioRemote");
                if (m.get("csrf") instanceof Boolean) cfg.csrf = (Boolean) m.get("csrf");
                if (m.get("login_path") instanceof String) cfg.loginPath = (String) m.get("login_path");
                if (m.get("loginPath") instanceof String) cfg.loginPath = (String) m.get("loginPath");
                Object sh = m.containsKey("studio_hosts") ? m.get("studio_hosts") : m.get("studioHosts");
                if (sh instanceof List<?>) {
                    for (Object h : (List<?>) sh) if (h instanceof String) cfg.studioHosts.add(((String) h).trim().toLowerCase(Locale.ROOT));
                }
                if (m.get("service_only") instanceof Boolean) cfg.serviceOnly = (Boolean) m.get("service_only");
                if (m.get("serviceOnly") instanceof Boolean) cfg.serviceOnly = (Boolean) m.get("serviceOnly");
            } catch (Exception ignored) {}
        }
        // LYN_ENV=production always wins over lyn.json: no dev mode, no Studio.
        if (isProductionEnv()) {
            cfg.dev = false;
            cfg.studio = false;
        }
        return cfg;
    }
}
