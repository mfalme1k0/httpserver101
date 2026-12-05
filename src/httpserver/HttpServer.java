package httpserver;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Owns the listening socket and the accept loop.
 *
 * Exercise 1  - accept one connection and echo bytes back.
 * Exercise 2  - reply with a fixed 200 OK response.
 * Exercise 4  - delegate to Router.
 * Exercise 5  - print Host and User-Agent headers.
 * Exercise 6  - responses can stream files from disk.
 * Exercise 8  - hand each connection to an ExecutorService.
 * Exercise 9  - keep-alive loop per connection.
 * Exercise 10 - delegate to Router, add access logging.
 */
public class HttpServer {
    private final String host;
    private final int port;
    private final String documentRoot;

    /** Bounded pool so a flood of clients cannot create unlimited threads. */
    private static final int WORKER_THREADS = 16;

    /**
     * Exercise 9: how long an idle persistent connection may wait for its next
     * request. Kept short because each open connection occupies a worker thread.
     */
    private static final int IDLE_TIMEOUT_MS = 5000;

    /** Exercise 9: close a connection after this many requests so one client cannot hog a worker. */
    private static final int MAX_REQUESTS_PER_CONNECTION = 100;

    public HttpServer(String host, int port, String documentRoot) {
        this.host = host;
        this.port = port;
        this.documentRoot = documentRoot;
    }

    public void start() throws Exception {
        Router router = new Router(documentRoot);
        ExecutorService workers = Executors.newFixedThreadPool(WORKER_THREADS);

        try (ServerSocket serverSocket = new ServerSocket()) {
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(InetAddress.getByName(host), port));
            System.out.printf("HTTP server listening on %s:%d (%d workers)%n",
                    host, port, WORKER_THREADS);

            // Accept loop never blocks on request handling (Exercise 8).
            while (true) {
                Socket client = serverSocket.accept();
                workers.submit(() -> handleConnection(client, router));
            }
        } finally {
            workers.shutdown();
            try {
                if (!workers.awaitTermination(5, TimeUnit.SECONDS)) {
                    workers.shutdownNow();
                }
            } catch (InterruptedException e) {
                workers.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }

    /**
     * Handles one client connection on a worker thread, serving requests in a
     * loop until the client or server decides to close it (Exercise 9).
     * Owns the socket and is responsible for closing it.
     *
     * All requests are read from the same buffered stream, so bytes of a second
     * (pipelined) request that arrived together with the first are not lost:
     * HttpRequest.parse consumes exactly one request, including its body.
     */
    private void handleConnection(Socket client, Router router) {
        try (client) {
            client.setSoTimeout(IDLE_TIMEOUT_MS);
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = client.getOutputStream();

            for (int served = 1; ; served++) {
                HttpResponse response;
                boolean keepAlive;
                try {
                    HttpRequest request = HttpRequest.parse(in);
                    if (request == null) return; // client closed the connection
                    System.out.printf("[%s] #%d Method: %s  Path: %s%n",
                            Thread.currentThread().getName(), served,
                            request.method(), request.path());
                    System.out.printf("Host: %s  User-Agent: %s%n",
                            request.header("Host"), request.header("User-Agent"));
                    keepAlive = wantsKeepAlive(request) && served < MAX_REQUESTS_PER_CONNECTION;
                    response = router.route(request);
                } catch (HttpRequest.BadRequestException e) {
                    System.out.println("Bad request: " + e.getMessage());
                    // The stream may be out of sync after a malformed request: always close.
                    keepAlive = false;
                    response = new HttpResponse()
                            .status(400)
                            .body("Bad Request: " + e.getMessage(), "text/plain; charset=utf-8");
                }

                response.header("Connection", keepAlive ? "keep-alive" : "close");
                if (keepAlive) {
                    response.header("Keep-Alive", "timeout=" + (IDLE_TIMEOUT_MS / 1000)
                            + ", max=" + (MAX_REQUESTS_PER_CONNECTION - served));
                }
                response.writeTo(out);

                if (!keepAlive) return;
            }
        } catch (SocketTimeoutException e) {
            // Idle timeout while waiting for the next request: normal, close quietly.
        } catch (IOException e) {
            System.err.println("Connection error: " + e.getMessage());
        }
    }

    /**
     * Decides whether to keep the connection open after this request.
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
}
