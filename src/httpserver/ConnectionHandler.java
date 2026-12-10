package httpserver;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Locale;

/**
 * Serves the requests of ONE connection (Exercises 9 and 10).
 *
 * It works on plain streams rather than a Socket, so it can be tested with
 * in-memory streams. Socket concerns (accepting, timeouts, closing) belong to
 * HttpServer; routing belongs to Router.
 *
 * Status codes produced here: 400 (malformed request) and 500 (Router failed).
 * The Router produces 200, 404 and 405.
 */
public class ConnectionHandler {
    /** How long an idle persistent connection waits for its next request. HttpServer applies it to the socket. */
    public static final int IDLE_TIMEOUT_MS = 5000;

    /** Close a connection after this many requests so one client cannot hog a worker. */
    public static final int MAX_REQUESTS_PER_CONNECTION = 100;

    private final Router router;
    private final AccessLog log;
    private final Middleware.Handler pipeline;

    public ConnectionHandler(Router router, AccessLog log) {
        this.router = router;
        this.log = log;

        // Build the pipeline once. Order: outermost → innermost.
        // Add or remove middlewares here as the server grows.
        this.pipeline = Middleware.chain(
                router::route,                 // final handler
                this::requestIdMiddleware,     // example middleware 1
                this::poweredByMiddleware      // example middleware 2
        );
    }

    /**
     * Reads requests from {@code rawIn} and writes responses to {@code out}
     * until either side closes. Everything is read from ONE buffered stream, so
     * bytes of a pipelined second request are not lost:
     * HttpRequest.parse consumes exactly one request, including its body.
     */
    public void serve(InputStream rawIn, OutputStream rawOut) throws IOException {
        InputStream in = rawIn instanceof BufferedInputStream ? rawIn : new BufferedInputStream(rawIn);
        // Buffered so status line, headers and a small body leave in one TCP segment
        // (HttpResponse.writeTo flushes once per response).
        OutputStream out = rawOut instanceof BufferedOutputStream ? rawOut : new BufferedOutputStream(rawOut);

        for (int served = 1; ; served++) {
            long start = System.nanoTime();
            HttpRequest request = null;
            HttpResponse response;
            boolean keepAlive;
            String note = null;

            try {
                request = HttpRequest.parse(in);
                if (request == null) return; // client closed the connection
                keepAlive = wantsKeepAlive(request) && served < MAX_REQUESTS_PER_CONNECTION;
                response = dispatch(request);
                if (response.status() >= 500) keepAlive = false;
            } catch (HttpRequest.BadRequestException e) {
                // The stream may be out of sync after a malformed request: always close.
                keepAlive = false;
                note = e.getMessage();
                response = HttpResponse.text(400, "Bad Request: " + e.getMessage());
            }

            response.header("Connection", keepAlive ? "keep-alive" : "close");
            if (keepAlive) {
                response.header("Keep-Alive", "timeout=" + (IDLE_TIMEOUT_MS / 1000)
                        + ", max=" + (MAX_REQUESTS_PER_CONNECTION - served));
            }
            response.writeTo(out);

            long millis = (System.nanoTime() - start) / 1_000_000;
            log.access(request == null ? null : request.method(),
                    request == null ? null : request.target(),
                    response.status(), millis, note);

            if (!keepAlive) return;
        }
    }

    /** A bug in a route must become a 500 for that client, never a dropped connection or a leaked stack trace. */
    private HttpResponse dispatch(HttpRequest request) {
        try {
            return pipeline.handle(request);
        } catch (RuntimeException e) {
            log.error("Unhandled exception while routing " + request.method() + " " + request.path(), e);
            return HttpResponse.text(500, "Internal Server Error");
        }
    }

    /**
     * HTTP/1.1 is persistent unless "Connection: close"; HTTP/1.0 is
     * close-by-default unless "Connection: keep-alive". The header is a
     * comma-separated, case-insensitive token list.
     */
    private static boolean wantsKeepAlive(HttpRequest request) {
        String connection = request.header("Connection");
        boolean close = false, keepAlive = false;
        if (connection != null) {
            for (String token : connection.split(",")) {
                String t = token.trim().toLowerCase(Locale.ROOT);
                if (t.equals("close")) close = true;
                if (t.equals("keep-alive")) keepAlive = true;
            }
        }
        if (close) return false;
        return request.version().equals("HTTP/1.1") || keepAlive;
    }

    // ---------- example middlewares (Bonus 2) ----------

    /**
     * Adds a unique X-Request-Id header to every response.
     * Useful for correlating access-log lines with client-side traces.
     */
    private HttpResponse requestIdMiddleware(HttpRequest request, Middleware.Handler next) {
        HttpResponse response = next.handle(request);
        if (response.header("X-Request-Id") == null) {
            response.header("X-Request-Id", Long.toHexString(System.nanoTime()));
        }
        return response;
    }

    /** Adds a Server / X-Powered-By style header. */
    private HttpResponse poweredByMiddleware(HttpRequest request, Middleware.Handler next) {
        HttpResponse response = next.handle(request);
        response.header("X-Powered-By", "httpserver101");
        return response;
    }
}
