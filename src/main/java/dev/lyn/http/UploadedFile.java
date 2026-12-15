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
