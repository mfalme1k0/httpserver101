package httpserver;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

/**
 * Exercise 10: simple access logging, one line per request:
 *
 *   2026-12-07T10:15:30Z GET /hello → 200 (3 ms)
 *
 * Request data comes from the client, so it is sanitized before being logged:
 * control characters (CR, ESC, ...) could otherwise forge log lines or mess
 * with a terminal.
 */
public class AccessLog {
    private static final int MAX_LOGGED_CHARS = 200;

    private final PrintStream out;

    /** Logs to stdout as UTF-8 (so "→" prints correctly whatever the platform charset). */
    public AccessLog() {
        this(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
    }

    public AccessLog(PrintStream out) {
        this.out = out;
    }

    /**
     * @param method null/"-" when the request could not be parsed
     * @param note   optional extra detail, e.g. why a request was rejected
     */
    public void access(String method, String path, int status, long millis, String note) {
        StringBuilder line = new StringBuilder()
                .append(Instant.now().truncatedTo(ChronoUnit.SECONDS)).append(' ')
                .append(clean(method)).append(' ')
                .append(clean(path)).append(" → ").append(status)
                .append(" (").append(millis).append(" ms)");
        if (note != null) line.append(" [").append(clean(note)).append(']');
        out.println(line); // single println: lines from different workers don't interleave
    }

    /** Server-side problems go to stderr with a stack trace when there is one. */
    public void error(String message, Throwable cause) {
        System.err.println(Instant.now().truncatedTo(ChronoUnit.SECONDS) + " ERROR " + message);
        if (cause != null) cause.printStackTrace();
    }

    private static String clean(String s) {
        if (s == null || s.isEmpty()) return "-";
        StringBuilder b = new StringBuilder(Math.min(s.length(), MAX_LOGGED_CHARS));
        for (int i = 0; i < s.length() && i < MAX_LOGGED_CHARS; i++) {
            char c = s.charAt(i);
            b.append(c < 0x20 || c == 0x7f ? '?' : c);
        }
        if (s.length() > MAX_LOGGED_CHARS) b.append("...");
        return b.toString();
    }
}
