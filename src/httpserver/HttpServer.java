package httpserver;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

/**
 * Owns the listening socket, the accept loop and the worker pool.
 * Nothing HTTP-specific lives here any more; it is composed from:
 *
 *   HttpServer  ->  ConnectionHandler  ->  HttpRequest.parse / Router / HttpResponse
 *                          \-> AccessLog
 *
 * Exercise 1  - accept connections.
 * Exercise 8  - hand each connection to an ExecutorService.
 * Exercise 10 - delegate everything else to ConnectionHandler.
 */
public class HttpServer {
    /** Bounded pool so a flood of clients cannot create unlimited threads. */
    private static final int WORKER_THREADS = 16;

    private final String host;
    private final int port;
    private final String documentRoot;

    public HttpServer(String host, int port, String documentRoot) {
        this.host = host;
        this.port = port;
        this.documentRoot = documentRoot;
    }

    public void start() throws Exception {
        AccessLog log = new AccessLog();
        ConnectionHandler handler = new ConnectionHandler(new Router(documentRoot), log);
        ExecutorService workers = Executors.newFixedThreadPool(WORKER_THREADS);

        try (ServerSocket serverSocket = new ServerSocket()) {
            serverSocket.setReuseAddress(true);
            serverSocket.bind(new InetSocketAddress(InetAddress.getByName(host), port));
            System.out.printf("HTTP server listening on %s:%d (%d workers)%n",
                    host, port, WORKER_THREADS);

            // The accept loop never blocks on request handling.
            while (true) {
                Socket client = serverSocket.accept();
                workers.execute(() -> serve(client, handler, log));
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

    /** Runs on a worker thread. Owns the socket: sets the idle timeout and always closes it. */
    private static void serve(Socket client, ConnectionHandler handler, AccessLog log) {
        try (client) {
            client.setSoTimeout(ConnectionHandler.IDLE_TIMEOUT_MS);
            // We already write each response as a unit; without this, Nagle's algorithm plus the
            // client's delayed ACK can stall the next small write by ~40 ms on keep-alive connections.
            client.setTcpNoDelay(true);
            handler.serve(client.getInputStream(), client.getOutputStream());
        } catch (SocketTimeoutException e) {
            // Idle timeout while waiting for the next request: normal, close quietly.
        } catch (IOException e) {
            log.error("Connection error: " + e.getMessage(), null);
        } catch (RuntimeException e) {
            log.error("Unexpected error while serving a connection", e);
        }
    }
}
