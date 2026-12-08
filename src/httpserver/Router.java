package httpserver;

import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;

/**
 * Maps a request to a response. Keep this free of socket code.
 *
 * Exercise 4  - GET /, GET /hello, 404 otherwise.
 * Exercise 6  - static files from public/ with path-traversal protection.
 * Exercise 7  - POST /echo, 405 for unsupported methods.
 * Bonus 1    - query strings: /hello?name=Ada, and GET /query echoes every parameter.
 * Exercise 10 - uses HttpResponse.text(...) for error responses; failures surface as exceptions
 *               and are turned into 500 by ConnectionHandler.
 */
public class Router {
    private final String documentRoot;

    public Router(String documentRoot) {
        this.documentRoot = documentRoot;
    }

    private static final String TEXT = "text/plain; charset=utf-8";

    private static final Map<String, String> MIME = Map.ofEntries(
            Map.entry("html", "text/html; charset=utf-8"),
            Map.entry("htm", "text/html; charset=utf-8"),
            Map.entry("css", "text/css; charset=utf-8"),
            Map.entry("js", "text/javascript; charset=utf-8"),
            Map.entry("json", "application/json"),
            Map.entry("txt", TEXT),
            Map.entry("xml", "application/xml"),
            Map.entry("png", "image/png"),
            Map.entry("jpg", "image/jpeg"),
            Map.entry("jpeg", "image/jpeg"),
            Map.entry("gif", "image/gif"),
            Map.entry("webp", "image/webp"),
            Map.entry("svg", "image/svg+xml"),
            Map.entry("ico", "image/x-icon"),
            Map.entry("pdf", "application/pdf"),
            Map.entry("woff2", "font/woff2"));

    /**
     * Exercise 4: GET /hello.
     * Exercise 6: every other GET is looked up as a file under the document root
     * ("/" maps to index.html); 404 if it doesn't exist or is outside the root.
     * Exercise 7: POST /echo echoes the request body; other methods -> 405.
     */
    public HttpResponse route(HttpRequest request) {
        String path = request.path(); // the query string is already split off
        String method = request.method();

        if (method.equals("GET")) {
            if (path.equals("/hello")) {
                String name = request.queryParam("name");
                return new HttpResponse().body(
                        name == null || name.isBlank() ? "Hello" : "Hello, " + name.strip(), TEXT);
            }
            if (path.equals("/query")) {
                return queryEcho(request);
            }
            return serveStatic(path);
        }

        if (method.equals("POST")) {
            if (path.equals("/echo")) {
                // Echo the raw body bytes with a sensible Content-Type.
                String ct = request.header("Content-Type");
                if (ct == null || ct.isBlank()) {
                    ct = "application/octet-stream";
                }
                return new HttpResponse().body(request.body(), ct);
            }
            // Known method, unknown path -> 404.
            return notFound();
        }

        // Unsupported method -> 405 Method Not Allowed.
        return HttpResponse.text(405, "Method Not Allowed").header("Allow", "GET, POST");
    }

    private HttpResponse serveStatic(String urlPath) {
        // Never trust the client's path: decode it, resolve it against the root,
        // and verify the result is still inside the root (also after symlinks).
        String decoded;
        try {
            decoded = URLDecoder.decode(urlPath.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return HttpResponse.text(400, "Bad Request: invalid percent-encoding");
        }
        if (decoded.indexOf('\0') >= 0) {
            return HttpResponse.text(400, "Bad Request: invalid path");
        }

        // Drop every leading '/', otherwise resolve() would treat it as an absolute path.
        int i = 0;
        while (i < decoded.length() && decoded.charAt(i) == '/') i++;
        String relative = decoded.substring(i);
        if (relative.isEmpty() || relative.endsWith("/")) {
            relative += "index.html"; // "/" -> index.html (no directory listings)
        }

        try {
            Path root = Path.of(documentRoot).toRealPath();
            Path file = root.resolve(relative).normalize();
            if (!file.startsWith(root)) return notFound();      // ../ traversal

            if (!Files.isRegularFile(file)) return notFound();  // missing, or a directory
            Path real = file.toRealPath();
            if (!real.startsWith(root)) return notFound();      // symlink pointing outside

            return new HttpResponse().bodyFile(real, Files.size(real), contentType(real));
        } catch (InvalidPathException | IOException e) {
            return notFound();
        }
    }

    private static String contentType(Path file) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String ext = dot < 0 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
        return MIME.getOrDefault(ext, "application/octet-stream");
    }

    /** Demo/debug route: one "name=value" line per query parameter value. */
    private static HttpResponse queryEcho(HttpRequest request) {
        StringBuilder out = new StringBuilder();
        request.query().forEach((name, values) ->
                values.forEach(v -> out.append(name).append('=').append(v).append('\n')));
        return new HttpResponse().body(out.toString(), TEXT);
    }

    private static HttpResponse notFound() {
        return HttpResponse.text(404, "Not Found");
    }
}
