package com.jarvis.ai;

/**
 * JARVIS V1022 Thermal-Aware Rendering Controller with Hysteresis.
 *
 * Monitors Android thermal status throughout long-video rendering and verification:
 * - NONE / LIGHT: normal operation.
 * - MODERATE: elevated state (reduces nonessential work between operations).
 * - SEVERE / CRITICAL / EMERGENCY / SHUTDOWN: emits THERMAL_COOLING_PAUSE, safely waits
 *   until the device cools to MODERATE or better for `requiredSafeChecks` consecutive polls
 *   (hysteresis prevents rapid pause/resume oscillation), emits THERMAL_RECOVERY_READY,
 *   then AUTO_RESUMING_RENDER.
 *
 * Never compromises resolution, FPS, sync, or visual quality silently.
 */
final class Sample4ThermalController {

    static final String STATE_NORMAL = "THERMAL_NORMAL";
    static final String STATE_ELEVATED = "THERMAL_ELEVATED";
    static final String STATE_COOLING_PAUSE = "THERMAL_COOLING_PAUSE";
    static final String STATE_RECOVERY_READY = "THERMAL_RECOVERY_READY";
    static final String STATE_AUTO_RESUMING = "AUTO_RESUMING_RENDER";

    static final long DEFAULT_POLL_INTERVAL_MS = 5_000L;
    static final long DEFAULT_MAX_WAIT_MS = 5L * 60_000L;
    static final int DEFAULT_REQUIRED_SAFE_CHECKS = 2;

    interface ThermalProvider {
        String readStatus();
    }

    interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    interface CancelCheck {
        void check() throws InterruptedException;
    }

    interface Listener {
        void onState(String stateTag);
    }

    private final ThermalProvider provider;
    private final Sleeper sleeper;
    private final long pollIntervalMs;
    private final long maxWaitMs;
    private final int requiredSafeChecks;
    private int pauseCount = 0;
    private String lastState = STATE_NORMAL;
    private String lastThermalLevel = "UNKNOWN";

    Sample4ThermalController(ThermalProvider provider) {
        this(provider, Thread::sleep, DEFAULT_POLL_INTERVAL_MS, DEFAULT_MAX_WAIT_MS, DEFAULT_REQUIRED_SAFE_CHECKS);
    }

    Sample4ThermalController(ThermalProvider provider, Sleeper sleeper,
                             long pollIntervalMs, long maxWaitMs, int requiredSafeChecks) {
        this.provider = provider != null ? provider : () -> "UNKNOWN";
        this.sleeper = sleeper != null ? sleeper : Thread::sleep;
        this.pollIntervalMs = Math.max(1L, pollIntervalMs);
        this.maxWaitMs = Math.max(this.pollIntervalMs, maxWaitMs);
        this.requiredSafeChecks = Math.max(1, requiredSafeChecks);
    }

    static boolean isSevereOrHigher(String thermal) {
        return "SEVERE".equals(thermal)
            || "CRITICAL".equals(thermal)
            || "EMERGENCY".equals(thermal)
            || "SHUTDOWN".equals(thermal);
    }

    static boolean isElevated(String thermal) {
        return "MODERATE".equals(thermal);
    }

    static boolean isSafeToResume(String thermal) {
        return "NONE".equals(thermal)
            || "LIGHT".equals(thermal)
            || "MODERATE".equals(thermal)
            || "UNKNOWN".equals(thermal);
    }

    int getPauseCount() {
        return pauseCount;
    }

    String getLastState() {
        return lastState;
    }

    String getLastThermalLevel() {
        return lastThermalLevel;
    }

    /**
     * Checks thermal state; if SEVERE+, pauses cleanly with hysteresis until cooled back down
     * or until cancelled / maxWaitMs reached. Returns true if a pause occurred.
     */
    boolean awaitSafeThermal(String phaseTag, CancelCheck cancel, Listener listener) throws InterruptedException {
        if (cancel != null) cancel.check();
        String status = normalize(provider.readStatus());
        lastThermalLevel = status;
        if (!isSevereOrHigher(status)) {
            if (isElevated(status)) {
                lastState = STATE_ELEVATED;
                // Gentle breather for elevated temperature without triggering a full pause.
                sleeper.sleep(Math.min(1_000L, pollIntervalMs));
            } else {
                lastState = STATE_NORMAL;
            }
            return false;
        }

        pauseCount++;
        lastState = STATE_COOLING_PAUSE;
        if (listener != null) {
            listener.onState(STATE_COOLING_PAUSE + "_" + status + "_" + safeTag(phaseTag));
        }

        long waitedMs = 0L;
        int safeStreak = 0;
        while (waitedMs < maxWaitMs) {
            sleepWithCancel(pollIntervalMs, cancel);
            waitedMs += pollIntervalMs;
            status = normalize(provider.readStatus());
            lastThermalLevel = status;
            if (isSafeToResume(status)) {
                safeStreak++;
                if (safeStreak >= requiredSafeChecks) {
                    lastState = STATE_RECOVERY_READY;
                    if (listener != null) {
                        listener.onState(STATE_RECOVERY_READY + "_" + status + "_" + safeTag(phaseTag));
                    }
                    lastState = STATE_AUTO_RESUMING;
                    if (listener != null) {
                        listener.onState(STATE_AUTO_RESUMING + "_" + safeTag(phaseTag));
                    }
                    return true;
                }
            } else {
                safeStreak = 0;
                // Re-emit cooling status periodically if still critically hot.
                if (waitedMs % (pollIntervalMs * 3L) == 0L && listener != null) {
                    listener.onState(STATE_COOLING_PAUSE + "_" + status + "_" + (waitedMs / 1000L) + "S");
                }
            }
        }
        // Max wait elapsed without shutdown: allow caller to proceed cautiously after cooling window.
        lastState = STATE_AUTO_RESUMING;
        if (listener != null) {
            listener.onState(STATE_AUTO_RESUMING + "_MAXWAIT_" + status + "_" + safeTag(phaseTag));
        }
        return true;
    }

    private void sleepWithCancel(long durationMs, CancelCheck cancel) throws InterruptedException {
        long slice = Math.min(1_000L, durationMs);
        long left = durationMs;
        while (left > 0L) {
            if (cancel != null) cancel.check();
            long step = Math.min(slice, left);
            sleeper.sleep(step);
            left -= step;
        }
        if (cancel != null) cancel.check();
    }

    private static String normalize(String s) {
        if (s == null || s.trim().isEmpty()) return "UNKNOWN";
        return s.trim().toUpperCase(java.util.Locale.ROOT);
    }

    private static String safeTag(String tag) {
        if (tag == null || tag.trim().isEmpty()) return "RENDER";
        return tag.trim().replaceAll("[^A-Za-z0-9_]", "_");
    }
}
