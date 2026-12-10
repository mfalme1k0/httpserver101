package httpserver;

/**
 * Bonus 2 – simple middleware system.
 *
 * A middleware receives the request and a "next" handler. It may:
 *   - call next.handle(request) and optionally wrap/modify the response,
 *   - short-circuit and return its own response,
 *   - throw; ConnectionHandler turns RuntimeExceptions into 500.
 *
 * Middlewares are pure: they never touch sockets or streams.
 */
@FunctionalInterface
public interface Middleware {

    HttpResponse handle(HttpRequest request, Handler next);

    /** The final destination of the chain (normally the Router). */
    @FunctionalInterface
    interface Handler {
        HttpResponse handle(HttpRequest request);
    }

    /**
     * Builds a single Handler by wrapping {@code finalHandler} with the given
     * middlewares. Middlewares are applied left-to-right (first middleware is
     * outermost).
     */
    static Handler chain(Handler finalHandler, Middleware... middlewares) {
        Handler current = finalHandler;
        // Apply in reverse so the first middleware becomes the outermost.
        for (int i = middlewares.length - 1; i >= 0; i--) {
            Middleware mw = middlewares[i];
            Handler next = current;
            current = request -> mw.handle(request, next);
        }
        return current;
    }
}
