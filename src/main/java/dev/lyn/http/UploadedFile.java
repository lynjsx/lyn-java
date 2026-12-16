package dev.lyn.http;

import dev.lyn.json.LynJson;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;

public final class UploadedFile implements LynJson.ToJson {
    public final String field;
    public final String filename;
    public final String contentType;
    public final byte[] bytes;

    public UploadedFile(String field, String filename, String contentType, byte[] bytes) {
        this.field = field == null ? "file" : field;
        this.filename = filename == null ? "upload.bin" : filename;
        this.contentType = contentType == null ? "application/octet-stream" : contentType;
        this.bytes = bytes == null ? new byte[0] : bytes;
    }

    public int size() { return bytes.length; }

    public Path saveTo(Path dest) throws IOException {
        if (dest.getParent() != null) Files.createDirectories(dest.getParent());
        Files.write(dest, bytes);
        return dest;
    }

    /**
     * The client filename reduced to a safe basename: no directories, no control characters, no leading dots,
     * at most 200 characters, never empty. Use this (not {@link #filename}) whenever the name touches a path.
     */
    public String safeFilename() {
        String n = filename.replace('\\', '/');
        int slash = n.lastIndexOf('/');
        if (slash >= 0) n = n.substring(slash + 1);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (c < 0x20 || c == 0x7f || c == ':' || c == '*' || c == '?' || c == '"' || c == '<' || c == '>' || c == '|') continue;
            sb.append(c);
        }
        String out = sb.toString().trim();
        while (out.startsWith(".")) out = out.substring(1);
        if (out.length() > 200) {
            int dot = out.lastIndexOf('.');
            String ext = dot > 0 && out.length() - dot <= 16 ? out.substring(dot) : "";
            out = out.substring(0, 200 - ext.length()) + ext;
        }
        return out.isEmpty() ? "upload.bin" : out;
    }

    /** Saves into {@code dir} under {@link #safeFilename()}, refusing anything that would land outside it. */
    public Path saveInto(Path dir) throws IOException {
        Path base = dir.toAbsolutePath().normalize();
        Path dest = base.resolve(safeFilename()).normalize();
        if (!dest.startsWith(base) || dest.equals(base)) throw new IOException("Upload path escapes " + base);
        return saveTo(dest);
    }

    @Override
    public Object toJsonValue() {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("field", field);
        m.put("filename", filename);
        m.put("content_type", contentType);
        m.put("size", size());
        return m;
    }
}
