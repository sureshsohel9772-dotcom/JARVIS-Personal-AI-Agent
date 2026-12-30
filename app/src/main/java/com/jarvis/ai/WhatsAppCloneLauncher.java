package com.jarvis.ai;

import android.content.ComponentName;
import android.content.Context;
import android.content.pm.LauncherActivityInfo;
import android.content.pm.LauncherApps;
import android.os.Process;
import android.os.UserHandle;
import android.os.UserManager;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * V1544 verified WhatsApp Clone profile discovery, launch, foreground verification,
 * and cross-profile restriction reporting for Moto G96 5G (Android 16).
 *
 * Strictly pure-logic core via injectable interfaces so all discovery, retry,
 * profile-isolation, and stale-recovery branches are unit-testable without an emulator.
 */
final class WhatsAppCloneLauncher {

    static final String PKG_WHATSAPP = "com.whatsapp";
    static final String PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b";
    static final String PKG_JARVIS = "com.jarvis.ai";

    // Mandatory V1544 diagnostic events (never log private chat contents).
    static final String EVENT_DISCOVERY_STARTED = "WHATSAPP_CLONE_DISCOVERY_STARTED";
    static final String EVENT_TARGET_VERIFIED = "WHATSAPP_CLONE_TARGET_VERIFIED";
    static final String EVENT_LAUNCH_ATTEMPTED = "WHATSAPP_CLONE_LAUNCH_ATTEMPTED";
    static final String EVENT_LAUNCH_FAILED = "WHATSAPP_CLONE_LAUNCH_FAILED";
    static final String EVENT_FOREGROUND_VERIFIED = "WHATSAPP_CLONE_FOREGROUND_VERIFIED";
    static final String EVENT_PROFILE_RESTRICTED = "WHATSAPP_CLONE_PROFILE_RESTRICTED";
    static final String EVENT_META_AI_CHAT_VERIFIED = "WHATSAPP_META_AI_CHAT_VERIFIED";
    static final String EVENT_PROMPT_VERIFIED = "WHATSAPP_PROMPT_VERIFIED";
    static final String EVENT_SEND_CONFIRMED = "WHATSAPP_SEND_CONFIRMED";
    static final String EVENT_IMAGE_GENERATED = "WHATSAPP_IMAGE_GENERATED";
    static final String EVENT_IMAGE_SAVED = "WHATSAPP_IMAGE_SAVED";
    static final String EVENT_IMAGE_VERIFIED = "WHATSAPP_IMAGE_VERIFIED";
    static final String EVENT_NEXT_SCENE_STARTED = "WHATSAPP_NEXT_SCENE_STARTED";
    static final String EVENT_STALE_AUTO_STATE_RECOVERED = "STALE_AUTO_STATE_RECOVERED";

    // Explicit failure reasons returned to Step 6 control flow & diagnostics.
    static final String REASON_PROFILE_RESTRICTED = EVENT_PROFILE_RESTRICTED;
    static final String REASON_NOT_INSTALLED = "WHATSAPP_CLONE_NOT_INSTALLED";
    static final String REASON_LAUNCH_FAILED = EVENT_LAUNCH_FAILED;
    static final String REASON_STAYED_BACKGROUND = "WHATSAPP_CLONE_STAYED_BACKGROUND";
    static final String REASON_FOREGROUND_TIMEOUT = "WHATSAPP_CLONE_FOREGROUND_TIMEOUT";

    static final int DEFAULT_MAX_LAUNCH_RETRIES = 2;
    static final long DEFAULT_FOREGROUND_TIMEOUT_MS = 6000L;
    static final long DEFAULT_POLL_INTERVAL_MS = 350L;

    static final List<String> CANDIDATE_PACKAGES = Collections.unmodifiableList(Arrays.asList(
        PKG_WHATSAPP,
        PKG_WHATSAPP_BUSINESS,
        "com.whatsapp.clone",
        "com.dualspace.whatsapp"
    ));

    private WhatsAppCloneLauncher() {}

    static final class ProfileTarget {
        final String packageName;
        final String componentClassName;
        final long userSerialNumber;
        final boolean primaryProfile;
        final String label;
        final String profileTag;
        final Object platformUserHandle;
        final Object platformComponent;

        ProfileTarget(
            String packageName,
            String componentClassName,
            long userSerialNumber,
            boolean primaryProfile,
            String label,
            String profileTag,
            Object platformUserHandle,
            Object platformComponent
        ) {
            this.packageName = packageName != null ? packageName : "";
            this.componentClassName = componentClassName != null ? componentClassName : "";
            this.userSerialNumber = userSerialNumber;
            this.primaryProfile = primaryProfile;
            this.label = label != null ? label : "";
            this.profileTag = profileTag != null ? profileTag : (primaryProfile ? "primary" : "clone");
            this.platformUserHandle = platformUserHandle;
            this.platformComponent = platformComponent;
        }

        boolean isCloneCandidate() {
            String lower = packageName.toLowerCase(Locale.ROOT);
            boolean dedicatedClonePkg = !PKG_WHATSAPP.equals(lower) && !PKG_WHATSAPP_BUSINESS.equals(lower)
                && UiCheckHelper.isWhatsAppPackage(lower);
            return !primaryProfile || dedicatedClonePkg;
        }

        String summary() {
            return packageName + "@" + profileTag + "(serial=" + userSerialNumber
                + (primaryProfile ? ",primary" : ",clone") + ")";
        }
    }

    static final class DiscoveryReport {
        final List<ProfileTarget> targets;
        final int visibleProfileCount;
        final boolean crossProfileRestricted;
        final String errorDetail;

        DiscoveryReport(
            List<ProfileTarget> targets,
            int visibleProfileCount,
            boolean crossProfileRestricted,
            String errorDetail
        ) {
            this.targets = targets != null ? new ArrayList<>(targets) : new ArrayList<>();
            this.visibleProfileCount = Math.max(0, visibleProfileCount);
            this.crossProfileRestricted = crossProfileRestricted;
            this.errorDetail = errorDetail != null ? errorDetail : "";
        }
    }

    static final class StartResult {
        final boolean started;
        final boolean profileRestricted;
        final String detail;

        StartResult(boolean started, boolean profileRestricted, String detail) {
            this.started = started;
            this.profileRestricted = profileRestricted;
            this.detail = detail != null ? detail : "";
        }

        static StartResult ok(String detail) {
            return new StartResult(true, false, detail);
        }

        static StartResult restricted(String detail) {
            return new StartResult(false, true, detail);
        }

        static StartResult failed(String detail) {
            return new StartResult(false, false, detail);
        }
    }

    interface ProfileProbe {
        DiscoveryReport discover();
    }

    interface ActivityStarter {
        StartResult start(ProfileTarget target);
    }

    interface ForegroundProbe {
        String foregroundPackage();
        boolean hasActiveWhatsAppWindow();
        String windowInfo();
    }

    interface Sleeper {
        void sleep(long ms) throws InterruptedException;
    }

    interface EventSink {
        void emit(String eventName, String detail);
    }

    static final class LaunchOutcome {
        final boolean foregroundVerified;
        final boolean launchAttempted;
        final boolean profileRestricted;
        final String targetPackage;
        final String profileTag;
        final String actualForegroundPackage;
        final String windowInfo;
        final int retryCount;
        final String failureReason;
        final String detail;
        final List<String> events;

        LaunchOutcome(
            boolean foregroundVerified,
            boolean launchAttempted,
            boolean profileRestricted,
            String targetPackage,
            String profileTag,
            String actualForegroundPackage,
            String windowInfo,
            int retryCount,
            String failureReason,
            String detail,
            List<String> events
        ) {
            this.foregroundVerified = foregroundVerified;
            this.launchAttempted = launchAttempted;
            this.profileRestricted = profileRestricted;
            this.targetPackage = targetPackage != null ? targetPackage : "";
            this.profileTag = profileTag != null ? profileTag : "";
            this.actualForegroundPackage = actualForegroundPackage != null ? actualForegroundPackage : "";
            this.windowInfo = windowInfo != null ? windowInfo : "";
            this.retryCount = Math.max(0, retryCount);
            this.failureReason = failureReason != null ? failureReason : "";
            this.detail = detail != null ? detail : "";
            this.events = events != null ? new ArrayList<>(events) : new ArrayList<>();
        }
    }

    /**
     * Select strictly a clone target (secondary Android user/profile or dedicated clone package).
     * Never silently fall back to the user's primary/personal WhatsApp profile.
     */
    static ProfileTarget selectCloneTarget(DiscoveryReport report) {
        if (report == null || report.targets.isEmpty()) return null;
        // Prefer secondary-profile com.whatsapp first (standard Android 16 Dual Apps / App Clone).
        for (ProfileTarget t : report.targets) {
            if (!t.primaryProfile && PKG_WHATSAPP.equalsIgnoreCase(t.packageName)) return t;
        }
        // Then any other secondary-profile WhatsApp package (e.g., com.whatsapp.w4b clone).
        for (ProfileTarget t : report.targets) {
            if (!t.primaryProfile && UiCheckHelper.isWhatsAppPackage(t.packageName)) return t;
        }
        // Then dedicated clone package names even if reported on primary profile.
        for (ProfileTarget t : report.targets) {
            if (t.isCloneCandidate() && UiCheckHelper.isWhatsAppPackage(t.packageName)) return t;
        }
        return null;
    }

    static LaunchOutcome discoverAndLaunch(
        int sceneNumber,
        int maxRetries,
        long foregroundTimeoutMs,
        long pollIntervalMs,
        ProfileProbe probe,
        ActivityStarter starter,
        ForegroundProbe foregroundProbe,
        Sleeper sleeper,
        EventSink sink
    ) throws InterruptedException {
        final List<String> events = new ArrayList<>();
        final EventSink emit = (event, detail) -> {
            events.add(event);
            if (sink != null) sink.emit(event, detail);
        };
        final int allowedAttempts = Math.max(1, maxRetries);
        final long timeoutMs = Math.max(0L, foregroundTimeoutMs);
        final long pollMs = Math.max(50L, pollIntervalMs);

        // If a verified WhatsApp Clone window is ALREADY active in foreground, verify immediately.
        String initialFg = safeFg(foregroundProbe);
        if (UiCheckHelper.isWhatsAppPackage(initialFg) && safeWaWindow(foregroundProbe)) {
            String winInfo = safeWin(foregroundProbe);
            emit.emit(EVENT_FOREGROUND_VERIFIED,
                "scene=" + sceneNumber + " pkg=" + initialFg + " window=" + winInfo + " alreadyForeground=true");
            return new LaunchOutcome(true, false, false, initialFg, "active", initialFg, winInfo,
                0, "", "WhatsApp window already active in foreground (" + initialFg + ").", events);
        }

        emit.emit(EVENT_DISCOVERY_STARTED,
            "scene=" + sceneNumber + " actualForeground=" + initialFg + " scanning Android profiles for WhatsApp Clone");

        DiscoveryReport discovery;
        try {
            discovery = probe != null ? probe.discover() : new DiscoveryReport(Collections.emptyList(), 0, false, "NO_PROBE");
        } catch (SecurityException se) {
            discovery = new DiscoveryReport(Collections.emptyList(), 0, true,
                "SecurityException during profile discovery: " + safeMsg(se.getMessage()));
        } catch (RuntimeException re) {
            discovery = new DiscoveryReport(Collections.emptyList(), 0, false,
                re.getClass().getSimpleName() + ": " + safeMsg(re.getMessage()));
        }
        if (discovery == null) {
            discovery = new DiscoveryReport(Collections.emptyList(), 0, false, "DISCOVERY_RETURNED_NULL");
        }

        ProfileTarget target = selectCloneTarget(discovery);
        if (target == null) {
            boolean hasPrimaryOnly = false;
            for (ProfileTarget t : discovery.targets) {
                if (t.primaryProfile && UiCheckHelper.isWhatsAppPackage(t.packageName)) {
                    hasPrimaryOnly = true;
                    break;
                }
            }
            if (discovery.crossProfileRestricted || hasPrimaryOnly) {
                String msg = discovery.crossProfileRestricted
                    ? ("Android cross-profile restriction prevented accessing WhatsApp Clone (profiles="
                        + discovery.visibleProfileCount + ", detail=" + discovery.errorDetail
                        + "). Personal WhatsApp was NOT launched.")
                    : ("Only personal/primary WhatsApp was visible (profiles=" + discovery.visibleProfileCount
                        + "). Android 16 hides cloned app profiles unless allowed by OEM Dual Apps; "
                        + "personal WhatsApp was NOT launched for safety.");
                emit.emit(EVENT_PROFILE_RESTRICTED,
                    "scene=" + sceneNumber + " actualForeground=" + initialFg + " profiles="
                        + discovery.visibleProfileCount + " reason=" + msg);
                return new LaunchOutcome(false, false, true, "", "restricted", initialFg, safeWin(foregroundProbe),
                    0, REASON_PROFILE_RESTRICTED, msg, events);
            }
            String msg = "WhatsApp Clone package/profile not found on device (profiles="
                + discovery.visibleProfileCount
                + (discovery.errorDetail.isEmpty() ? "" : ", error=" + discovery.errorDetail) + ").";
            emit.emit(EVENT_LAUNCH_FAILED,
                "scene=" + sceneNumber + " actualForeground=" + initialFg + " reason=" + REASON_NOT_INSTALLED + " " + msg);
            return new LaunchOutcome(false, false, false, "", "", initialFg, safeWin(foregroundProbe),
                0, REASON_NOT_INSTALLED, msg, events);
        }

        emit.emit(EVENT_TARGET_VERIFIED,
            "scene=" + sceneNumber + " target=" + target.summary() + " label=" + target.label);

        String lastFailureReason = REASON_LAUNCH_FAILED;
        String lastDetail = "";
        int attemptsMade = 0;

        for (int attempt = 1; attempt <= allowedAttempts; attempt++) {
            attemptsMade = attempt;
            emit.emit(EVENT_LAUNCH_ATTEMPTED,
                "scene=" + sceneNumber + " target=" + target.summary()
                    + " attempt=" + attempt + "/" + allowedAttempts + " actualForeground=" + safeFg(foregroundProbe));

            StartResult startResult;
            try {
                startResult = starter != null ? starter.start(target) : StartResult.failed("NO_STARTER");
            } catch (SecurityException se) {
                startResult = StartResult.restricted("SecurityException launching clone profile: " + safeMsg(se.getMessage()));
            } catch (RuntimeException re) {
                startResult = StartResult.failed(re.getClass().getSimpleName() + ": " + safeMsg(re.getMessage()));
            }
            if (startResult == null) startResult = StartResult.failed("START_RESULT_NULL");

            if (startResult.profileRestricted) {
                String msg = "Android blocked cross-profile launch of " + target.summary()
                    + ": " + startResult.detail + ". Personal WhatsApp was NOT launched.";
                emit.emit(EVENT_PROFILE_RESTRICTED,
                    "scene=" + sceneNumber + " target=" + target.summary()
                        + " retry=" + attempt + " actualForeground=" + safeFg(foregroundProbe) + " detail=" + msg);
                return new LaunchOutcome(false, true, true, target.packageName, target.profileTag,
                    safeFg(foregroundProbe), safeWin(foregroundProbe), attempt,
                    REASON_PROFILE_RESTRICTED, msg, events);
            }

            if (!startResult.started) {
                lastFailureReason = REASON_LAUNCH_FAILED;
                lastDetail = "Failed to start " + target.summary() + " (attempt " + attempt + "/" + allowedAttempts
                    + "): " + startResult.detail;
                emit.emit(EVENT_LAUNCH_FAILED,
                    "scene=" + sceneNumber + " target=" + target.summary()
                        + " retry=" + attempt + " actualForeground=" + safeFg(foregroundProbe) + " detail=" + lastDetail);
                if (attempt < allowedAttempts && sleeper != null) {
                    sleeper.sleep(Math.min(400L, pollMs));
                }
                continue;
            }

            // Bounded async foreground verification after launch intent/LauncherApps call succeeded.
            long waited = 0L;
            while (true) {
                String fg = safeFg(foregroundProbe);
                boolean waWin = safeWaWindow(foregroundProbe);
                String winInfo = safeWin(foregroundProbe);
                if (UiCheckHelper.isWhatsAppPackage(fg) && waWin) {
                    emit.emit(EVENT_FOREGROUND_VERIFIED,
                        "scene=" + sceneNumber + " target=" + target.summary()
                            + " actualForeground=" + fg + " window=" + winInfo
                            + " retry=" + attempt + " waitedMs=" + waited);
                    return new LaunchOutcome(true, true, false, target.packageName, target.profileTag,
                        fg, winInfo, attempt, "",
                        "WhatsApp Clone verified in foreground (" + target.summary() + ", window=" + winInfo + ").",
                        events);
                }
                if (waited >= timeoutMs) {
                    boolean stayedJarvis = PKG_JARVIS.equalsIgnoreCase(fg);
                    lastFailureReason = stayedJarvis ? REASON_STAYED_BACKGROUND : REASON_FOREGROUND_TIMEOUT;
                    lastDetail = "Launched " + target.summary() + " (attempt " + attempt + "/" + allowedAttempts
                        + "), but foreground remained '" + fg + "' (waWindow=" + waWin + ", waitedMs=" + waited + ").";
                    break;
                }
                if (sleeper != null) sleeper.sleep(pollMs);
                waited += pollMs;
            }

            emit.emit(EVENT_LAUNCH_FAILED,
                "scene=" + sceneNumber + " target=" + target.summary()
                    + " retry=" + attempt + " reason=" + lastFailureReason
                    + " actualForeground=" + safeFg(foregroundProbe) + " detail=" + lastDetail);
        }

        return new LaunchOutcome(false, attemptsMade > 0, false, target.packageName, target.profileTag,
            safeFg(foregroundProbe), safeWin(foregroundProbe), attemptsMade,
            lastFailureReason, lastDetail, events);
    }

    static boolean isStaleSession(
        boolean isRunning,
        String activeProjectId,
        int activeScene,
        long lastHeartbeatElapsedMs,
        String expectedProjectId,
        int expectedScene,
        String actualForegroundPackage,
        long nowElapsedMs,
        long maxIdleMs,
        long explicitResumeJarvisGraceMs
    ) {
        if (!isRunning) return false;
        if (expectedProjectId != null && !expectedProjectId.isEmpty()
            && activeProjectId != null && !activeProjectId.isEmpty()
            && !expectedProjectId.equals(activeProjectId)) {
            return true;
        }
        if (expectedScene > 0 && activeScene > 0 && expectedScene != activeScene) {
            return true;
        }
        long ageMs = Math.max(0L, nowElapsedMs - lastHeartbeatElapsedMs);
        if (lastHeartbeatElapsedMs <= 0L || ageMs >= Math.max(1000L, maxIdleMs)) {
            return true;
        }
        // When user explicitly taps Resume while com.jarvis.ai is still in foreground and the session
        // has already lived beyond the short startup grace window, treat the old waiting flag as stale.
        return PKG_JARVIS.equalsIgnoreCase(actualForegroundPackage != null ? actualForegroundPackage.trim() : "")
            && ageMs >= Math.max(500L, explicitResumeJarvisGraceMs);
    }

    /**
     * Real Android 16 (Moto G96 5G) LauncherApps/UserManager implementation.
     * Gracefully reports cross-profile restrictions instead of crashing or launching personal WhatsApp.
     */
    static LaunchOutcome launchOnAndroid(
        Context context,
        JarvisAccessibilityService service,
        int sceneNumber,
        int maxRetries,
        long foregroundTimeoutMs,
        long pollIntervalMs,
        EventSink sink
    ) throws InterruptedException {
        final Context appCtx = context != null ? context.getApplicationContext() : null;
        final LauncherApps launcherApps = appCtx != null
            ? (LauncherApps) appCtx.getSystemService(Context.LAUNCHER_APPS_SERVICE) : null;
        final UserManager userManager = appCtx != null
            ? (UserManager) appCtx.getSystemService(Context.USER_SERVICE) : null;
        final UserHandle myHandle = Process.myUserHandle();

        ProfileProbe probe = () -> {
            if (launcherApps == null) {
                return new DiscoveryReport(Collections.emptyList(), 0, true, "LAUNCHER_APPS_UNAVAILABLE");
            }
            List<UserHandle> profiles;
            boolean restricted = false;
            String error = "";
            try {
                profiles = launcherApps.getProfiles();
            } catch (SecurityException se) {
                return new DiscoveryReport(Collections.emptyList(), 0, true,
                    "getProfiles SecurityException: " + safeMsg(se.getMessage()));
            } catch (RuntimeException re) {
                return new DiscoveryReport(Collections.emptyList(), 0, false,
                    "getProfiles " + re.getClass().getSimpleName() + ": " + safeMsg(re.getMessage()));
            }
            if (profiles == null) profiles = Collections.emptyList();
            List<ProfileTarget> found = new ArrayList<>();
            for (UserHandle handle : profiles) {
                if (handle == null) continue;
                boolean isPrimary = myHandle != null && myHandle.equals(handle);
                long serial = 0L;
                try {
                    if (userManager != null) serial = userManager.getSerialNumberForUser(handle);
                } catch (RuntimeException ignored) {}
                String tag = isPrimary ? "primary" : ("clone_u" + serial);
                for (String pkg : CANDIDATE_PACKAGES) {
                    try {
                        List<LauncherActivityInfo> acts = launcherApps.getActivityList(pkg, handle);
                        if (acts == null || acts.isEmpty()) continue;
                        LauncherActivityInfo info = acts.get(0);
                        ComponentName comp = info.getComponentName();
                        CharSequence lbl = info.getLabel();
                        found.add(new ProfileTarget(
                            comp != null ? comp.getPackageName() : pkg,
                            comp != null ? comp.getClassName() : "",
                            serial,
                            isPrimary,
                            lbl != null ? lbl.toString() : pkg,
                            tag,
                            handle,
                            comp
                        ));
                    } catch (SecurityException se) {
                        restricted = true;
                        error = "getActivityList(" + pkg + "," + tag + "): " + safeMsg(se.getMessage());
                    } catch (RuntimeException re) {
                        if (error.isEmpty()) {
                            error = "getActivityList(" + pkg + "," + tag + "): " + re.getClass().getSimpleName();
                        }
                    }
                }
            }
            return new DiscoveryReport(found, profiles.size(), restricted, error);
        };

        ActivityStarter starter = target -> {
            if (launcherApps == null) {
                return StartResult.restricted("LauncherApps service unavailable");
            }
            if (!(target.platformUserHandle instanceof UserHandle)
                || !(target.platformComponent instanceof ComponentName)) {
                return StartResult.failed("Invalid profile component handle for " + target.summary());
            }
            try {
                launcherApps.startMainActivity(
                    (ComponentName) target.platformComponent,
                    (UserHandle) target.platformUserHandle,
                    null,
                    null
                );
                return StartResult.ok("LauncherApps.startMainActivity dispatched for " + target.summary());
            } catch (SecurityException se) {
                return StartResult.restricted("LauncherApps.startMainActivity blocked: " + safeMsg(se.getMessage()));
            } catch (RuntimeException re) {
                return StartResult.failed(re.getClass().getSimpleName() + ": " + safeMsg(re.getMessage()));
            }
        };

        ForegroundProbe fgProbe = new ForegroundProbe() {
            @Override
            public String foregroundPackage() {
                if (service == null) return "";
                return service.getLiveForegroundPackageName();
            }

            @Override
            public boolean hasActiveWhatsAppWindow() {
                return service != null && WhatsAppCloneAccessProbe.activeWhatsAppVisible(service);
            }

            @Override
            public String windowInfo() {
                if (service == null) return "NO_SERVICE";
                return service.getLiveForegroundWindowSummary();
            }
        };

        return discoverAndLaunch(
            sceneNumber,
            maxRetries,
            foregroundTimeoutMs,
            pollIntervalMs,
            probe,
            starter,
            fgProbe,
            Thread::sleep,
            sink
        );
    }

    private static String safeFg(ForegroundProbe p) {
        if (p == null) return "";
        String s = p.foregroundPackage();
        return s != null ? s.trim() : "";
    }

    private static boolean safeWaWindow(ForegroundProbe p) {
        return p != null && p.hasActiveWhatsAppWindow();
    }

    private static String safeWin(ForegroundProbe p) {
        if (p == null) return "";
        String s = p.windowInfo();
        return s != null ? s.trim() : "";
    }

    private static String safeMsg(String msg) {
        return msg == null ? "" : msg.trim().replaceAll("\\s+", " ");
    }
}
