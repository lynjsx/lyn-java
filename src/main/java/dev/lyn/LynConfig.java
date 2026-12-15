package dev.lyn;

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

    public LynConfig(Path root) {
        this.root = root.toAbsolutePath().normalize();
        this.uiDir = this.root.resolve("ui");
        this.publicDir = this.root.resolve("public");
        this.cacheDir = this.root.resolve(".lyn-cache");
        String env = System.getenv("LYN_ENV");
        if ("production".equalsIgnoreCase(env)) this.dev = false;
    }

    public LynConfig(Path root, Path uiDir, Path publicDir, Path cacheDir,
                     String title, String navigation, String rpcPath, String livePath,
                     boolean dev, boolean studio) {
        this.root = root.toAbsolutePath().normalize();
        this.uiDir = uiDir;
        this.publicDir = publicDir;
        this.cacheDir = cacheDir;
        this.title = title;
        this.navigation = navigation;
        this.rpcPath = rpcPath;
        this.livePath = livePath;
        this.dev = dev;
        this.studio = studio;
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
            } catch (Exception ignored) {}
        }
        return cfg;
    }
}
