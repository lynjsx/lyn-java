# File Uploads & Cloud Storage (`LynStorage`)

Lyn Java handles `multipart/form-data` uploads natively in `LynRequest` and persists files to either **`LocalDisk`** or pure-Java AWS Signature V4 **`S3Disk`** (compatible with **Amazon S3, Cloudflare R2, DigitalOcean Spaces, and MinIO** — with **zero AWS SDK JARs**).

## Configuring Storage Disks

```java
import dev.lyn.storage.LynStorage;
import java.nio.file.Paths;

// Local disk (automatically blocks `..` path traversal)
LynStorage.register("local", new LynStorage.LocalDisk(
    Paths.get("public/uploads"),
    "/uploads"
));

// S3 / Cloudflare R2 / MinIO (zero dependencies, pure-Java SigV4)
LynStorage.register("s3", new LynStorage.S3Disk(
    LynEnv.require("S3_BUCKET"),
    LynEnv.get("S3_REGION", "auto"),
    LynEnv.get("S3_ENDPOINT", ""),
    LynEnv.require("S3_ACCESS_KEY"),
    LynEnv.require("S3_SECRET_KEY")
));
```

## Reading & Writing Objects

```java
LynStorage.Disk disk = LynStorage.disk("local");
disk.put("reports/q4.txt", "Revenue up 24%");

if (disk.exists("reports/q4.txt")) {
    byte[] data = disk.get("reports/q4.txt");
}

disk.delete("reports/q4.txt");

List<String> keys = disk.list("reports/");          // LocalDisk (S3Disk: not yet)
disk.copy("reports/q4.txt", "archive/q4.txt");
disk.move("tmp/upload.bin", "files/42.bin");
try (InputStream in = disk.stream("files/42.bin")) { /* ... */ }
```

## Signed Download Links (any disk)

```java
String link = LynStorage.signedUrl("local", "invoices/2026-01.pdf", 900); // /_lyn/storage/local?key=...&expires=...&signature=...
```

The app serves the link until it expires, to whoever holds it: HMAC with the app secret, downloaded as an attachment (sandboxed, never rendered on your origin).

## Presigned S3 / R2 URLs (SigV4)

Generate time-limited presigned `GET` or `PUT` URLs without any third-party SDK:

```java
LynStorage.S3Disk s3 = (LynStorage.S3Disk) LynStorage.disk("s3");
String downloadUrl = s3.signedUrl("invoices/2026-01.pdf", "GET", 900);
String directUploadUrl = s3.signedUrl("uploads/avatar.png", "PUT", 300);
```

## Receiving Multipart Uploads with Live Browser Progress

In a `.lynj` endpoint:

```java
@Route(value = "/api/upload", methods = {"POST"})
public Map<String, Object> uploadFile(LynRequest req) {
    UploadedFile f = req.file("file");
    if (f == null) throw new LynErrors.HttpError("No file provided", 400);
    f.validate(5_000_000, "image/png", "image/jpeg", "application/pdf"); // 422 otherwise
    String key = "attachments/" + f.safeName(); // random name, extension from the real content
    LynStorage.disk("local").put(key, f.bytes);
    return mapOf("ok", true, "filename", f.filename, "size", f.bytes.length, "key", key);
}
```

In a `.lynj` component, wire `call()` for automatic `XMLHttpRequest` 0–100% progress updates:

```java
LynCall up = call("/api/upload", mapOf("method", "POST", "lazy", true));
// <input type="file" onChange={e -> { up.run(e.target.files[0]); }} />
// Progress bar width: up.progress + "%"
```

## Upload Safety

- `UploadedFile.contentType` is what the client claims. `detectedType()` reads the file's magic bytes instead (PNG, JPEG, GIF, WebP, PDF, ZIP, MP4, and HTML/SVG/XML markup), and `validate(maxBytes, allowedTypes...)` checks the claim and the bytes against your allow-list (`"image/*"` works): a script named `avatar.png` is refused with `422`. HTML, SVG and XML run script when opened from your origin, so they pass only when listed by exact name.
- `safeName()` returns a random file name with the extension of the detected type. Prefer it for anything you store under `public/` or serve back.
- SVG files served from `public/` get a `Content-Security-Policy` with `sandbox`, so scripts inside them don't run.
- `LocalDisk` refuses keys that resolve through a symbolic link to a place outside its root.
- `UploadedFile.filename` is the raw name the client sent. Use `safeFilename()` (basename only; no `../`, control characters or leading dots; at most 200 chars) when building keys or paths, or `file.saveInto(dir)`, which uses it and refuses to write outside `dir`.
- Request bodies are capped by `max_body_bytes` in `lyn.json` (default 10 MiB). Larger uploads get `413`. Raise the cap for apps that accept big files.
