package httpserver;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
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
     * Handles a single client connection on a worker thread.
     * Owns the socket and is responsible for closing it.
     */
    private void handleConnection(Socket client, Router router) {
        try (client) {
            client.setSoTimeout(5000);
            InputStream in = new BufferedInputStream(client.getInputStream());

            HttpResponse response;
            try {
                HttpRequest request = HttpRequest.parse(in);
                if (request == null) return; // client connected and left
                System.out.printf("[%s] Method: %s  Path: %s%n",
                        Thread.currentThread().getName(),
                        request.method(), request.path());
                System.out.printf("Host: %s  User-Agent: %s%n",
                        request.header("Host"), request.header("User-Agent"));
                response = router.route(request).header("Connection", "close");
            } catch (HttpRequest.BadRequestException e) {
                System.out.println("Bad request: " + e.getMessage());
                response = new HttpResponse()
                        .status(400)
                        .header("Connection", "close")
                        .body("Bad Request: " + e.getMessage(), "text/plain; charset=utf-8");
            }

            OutputStream out = client.getOutputStream();
            response.writeTo(out);
        } catch (IOException e) {
            System.err.println("Connection error: " + e.getMessage());
        }
    }
}
