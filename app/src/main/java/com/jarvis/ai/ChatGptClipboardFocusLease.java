package com.jarvis.ai;

/** One short-lived restoration right, created only by a focused clipboard activity. */
final class ChatGptClipboardFocusLease {
    private static final long VALID_MS = 10000L;
    private long expiresAt = -1L;

    synchronized void record(long elapsedMs) {
        expiresAt = elapsedMs + VALID_MS;
    }

    synchronized boolean active(long elapsedMs) {
        return expiresAt >= 0L && elapsedMs <= expiresAt;
    }

    synchronized boolean consume(long elapsedMs) {
        boolean allowed = active(elapsedMs);
        expiresAt = -1L;
        return allowed;
    }

    synchronized void clear() {
        expiresAt = -1L;
    }
}
