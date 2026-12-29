package com.jarvis.ai;

import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.SystemClock;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Real Android AutomationDriver backed by PackageManager Intents and JarvisAccessibilityService.
 */
public class AccessibilityAutomationDriver implements AutomationDriver {

    private static final long IPC_TIMEOUT_MS = 6500L;
    private static final long POLL_INTERVAL_MS = 350L;

    private final Context appContext;

    public AccessibilityAutomationDriver(Context context) {
        if (context == null) {
            throw new IllegalArgumentException("Context is required.");
        }
        this.appContext = context.getApplicationContext();
    }

    @Override public boolean supportsAdaptiveUiActions() { return true; }
    @Override public boolean supportsFlowOutputQualityPolicy() { return true; }

    @Override public String readVerifiedControl(String targetPackage, String action) {
        return appContext.getSharedPreferences("jarvis_verified_ui_actions", Context.MODE_PRIVATE)
            .getString(targetPackage + ":" + action, "");
    }

    @Override public void rememberVerifiedControl(String targetPackage, String action, UiElementInfo control) {
        String encoded = UiActionMemory.encode(control);
        if (!encoded.isEmpty()) appContext.getSharedPreferences("jarvis_verified_ui_actions", Context.MODE_PRIVATE)
            .edit().putString(targetPackage + ":" + action, encoded).apply();
    }

    @Override public String chatGptDraftState(String expected) {
        if (Thread.currentThread().isInterrupted()) return "UNKNOWN";
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.inspectChatGptDraft(appContext, expected, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return "UNKNOWN_TIMEOUT";
        if (ref.get() == null) return "UNKNOWN_NO_RESULT";
        if (!ref.get().ok) return "UNKNOWN_" + ref.get().code.name();
        return ref.get().detail;
    }

    @Override public ActionOutcome dismissChatGptKeyboard(String expected) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("chatgpt");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.dismissChatGptKeyboard(appContext, expected, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override public ActionOutcome findChatGptVisualSend(String expected) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("chatgpt");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findChatGptVisualSend(appContext, expected, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome findChatGptVisualBottom() {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("chatgpt");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findChatGptVisualBottom(appContext, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome setNativeMetaAiComposer(UiElementInfo composer,String expectedPrompt) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("meta_ai");
        CountDownLatch latch=new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref=new AtomicReference<>();
        JarvisAccessibilityService.setNativeMetaAiComposer(appContext,composer,expectedPrompt,res->{
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(),false);
    }

    @Override
    public ActionOutcome dispatchNativeMetaAiSend(String expectedPrompt,UiElementInfo send,boolean preferGesture) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("meta_ai");
        CountDownLatch latch=new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref=new AtomicReference<>();
        JarvisAccessibilityService.dispatchNativeMetaAiSend(appContext,expectedPrompt,res->{
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(),false);
    }

    @Override
    public ActionOutcome findMetaAiVisualSend(String expectedPrompt) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("meta_ai");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findMetaAiVisualSend(appContext, expectedPrompt, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome findMetaAiVisualImage(String expectedPrompt) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("meta_ai");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findMetaAiVisualImage(appContext, expectedPrompt, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome findMetaAiVisualImageForVerifiedTurn(String expectedPrompt,UiElementInfo collapsedAnchor) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("meta_ai");
        CountDownLatch latch=new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref=new AtomicReference<>();
        JarvisAccessibilityService.findMetaAiVisualImageForVerifiedTurn(appContext,expectedPrompt,collapsedAnchor,res->{
            ref.set(res);latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(),false);
    }

    @Override
    public ActionOutcome findMetaAiVisualClose() {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("meta_ai");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findMetaAiVisualClose(appContext, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome findMetaAiVisualDownload() {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("meta_ai");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findMetaAiVisualDownload(appContext, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome findFlowPickerVisualThumbnail(
        String expectedImagePath,
        String expectedImageSha256,
        int sceneNumber,
        String expectedDisplayName
    ) {
        return findFlowPickerVisualThumbnail(expectedImagePath, expectedImageSha256, "", sceneNumber, expectedDisplayName);
    }

    @Override
    public ActionOutcome findFlowPickerVisualThumbnail(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        int sceneNumber,
        String expectedDisplayName
    ) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("file_picker");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findFlowPickerVisualThumbnail(
            appContext, expectedImagePath, expectedImageSha256, fallbackJpegRef, sceneNumber, expectedDisplayName, res -> {
                ref.set(res); latch.countDown();
            });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome verifyFlowAttachmentVisualMatch(
        String expectedImagePath,
        String expectedImageSha256
    ) {
        return verifyFlowAttachmentVisualMatch(expectedImagePath, expectedImageSha256, "", null);
    }

    @Override
    public ActionOutcome verifyFlowAttachmentVisualMatch(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegPath
    ) {
        return verifyFlowAttachmentVisualMatch(expectedImagePath, expectedImageSha256, fallbackJpegPath, null);
    }

    @Override
    public ActionOutcome verifyFlowAttachmentVisualMatch(
        String expectedImagePath,
        String expectedImageSha256,
        String fallbackJpegRef,
        java.util.List<String> otherSceneImagePaths
    ) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("google_flow");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.verifyFlowAttachmentVisualMatch(
            appContext, expectedImagePath, expectedImageSha256, fallbackJpegRef, otherSceneImagePaths, res -> {
                ref.set(res); latch.countDown();
            });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public boolean supportsFlowVisualDownloadNavigation() { return true; }

    @Override
    public ActionOutcome inspectFlowNavigationVisual() {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("google_flow");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.inspectFlowNavigationVisual(appContext, result -> {
            ref.set(result);
            latch.countDown();
        });
        try {
            if (!latch.await(14L, TimeUnit.SECONDS)) return awaitFailure();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return awaitFailure();
        }
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome findFlowPickerFromThisDeviceVisual() {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("file_picker");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.findFlowPickerFromThisDeviceVisual(appContext, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public boolean isKeyboardVisible() {
        return JarvisAccessibilityService.isInputMethodWindowVisible(appContext);
    }

    @Override
    public ActionOutcome dismissPickerKeyboard() {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("file_picker");
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.dismissPickerKeyboard(appContext, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome dismissTargetKeyboard(String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.dismissTargetKeyboard(appContext, targetAlias, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome focusAndPasteText(
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetAlias
    ) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.focusAndPasteText(
            appContext, viewId, contentDesc, text, inputText, targetAlias, res -> {
                ref.set(res); latch.countDown();
            });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome submitSearchAction(String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        CountDownLatch latch = new CountDownLatch(1);
        AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.submitSearchAction(appContext, targetAlias, res -> {
            ref.set(res); latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome tryLaunchFlowShareIntent(String contentUriString, String mimeType) {
        if (contentUriString == null || contentUriString.trim().isEmpty()) {
            return ActionOutcome.error("INVALID_ARGUMENT", "Missing content URI.", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }
        String safeMime = (mimeType != null && !mimeType.trim().isEmpty()) ? mimeType.trim() : "image/*";
        try {
            Uri uri = Uri.parse(contentUriString.trim());
            if (!"content".equalsIgnoreCase(uri.getScheme())) {
                return ActionOutcome.error("SECURITY_REJECTED", "Only content:// URIs allowed for Flow share.", "");
            }
            PackageManager pm = appContext.getPackageManager();
            if (pm == null) {
                return ActionOutcome.error("UNSUPPORTED_NOT_DECLARED", "PackageManager unavailable.", "");
            }
            Intent sendIntent = new Intent(Intent.ACTION_SEND);
            sendIntent.setPackage(JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            sendIntent.setType(safeMime);
            sendIntent.putExtra(Intent.EXTRA_STREAM, uri);
            sendIntent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            android.content.ComponentName resolved = sendIntent.resolveActivity(pm);
            if (resolved == null) {
                return ActionOutcome.error(
                    "UNSUPPORTED_NOT_DECLARED",
                    "UNSUPPORTED_NOT_DECLARED: Google Flow does not expose an ACTION_SEND receiver for " + safeMime + ".",
                    JarvisAccessibilityService.PKG_GOOGLE_FLOW
                );
            }
            appContext.startActivity(sendIntent);
            return ActionOutcome.success("LAUNCHED", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        } catch (ActivityNotFoundException e) {
            return ActionOutcome.error("UNSUPPORTED_NOT_DECLARED", "UNSUPPORTED_NOT_DECLARED", JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        } catch (RuntimeException e) {
            return ActionOutcome.error("ACTION_FAILED", "Share intent failed: " + e.getMessage(), JarvisAccessibilityService.PKG_GOOGLE_FLOW);
        }
    }

    @Override
    public void cancelPendingOperations() {
        JarvisAccessibilityService.cancelPendingAutomationOperations();
    }

    @Override
    public void beginSession(String targetAlias) {
        JarvisAccessibilityService.beginAutomationSession(targetAlias);
    }

    @Override
    public String getObservedForegroundPackage() {
        return JarvisAccessibilityService.getObservedForegroundPackage();
    }

    @Override
    public long getUiTransitionSequence() {
        return JarvisAccessibilityService.getUiTransitionSequence();
    }

    @Override
    public NotificationSignal getRecentTargetNotification(String targetAlias, long maxAgeMs) {
        return JarvisAccessibilityService.getRecentTargetNotification(appContext, targetAlias, maxAgeMs);
    }

    @Override
    public boolean isAccessibilityRegistered() {
        return JarvisBridge.isAccessibilityServiceRegistered(appContext);
    }

    @Override
    public boolean isAccessibilityConnected() {
        if (!isAccessibilityRegistered()) {
            return false;
        }
        JarvisAccessibilityService.ServiceSnapshot snap =
            JarvisAccessibilityService.getStatusSnapshot(appContext);
        return snap.connected && !snap.interrupted;
    }

    @Override
    public boolean launchApp(String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return false;
        if (targetAlias == null) {
            return false;
        }
        String key = targetAlias.trim().toLowerCase(Locale.ROOT);
        PackageManager pm = appContext.getPackageManager();
        if (pm == null) {
            return false;
        }

        if (isGoogleFlowAlias(key)) {
            ActionOutcome already = inspectScreen("google_flow");
            if (already.ok && JarvisAccessibilityService.PKG_GOOGLE_FLOW.equals(already.targetPackage)) {
                return true;
            }
            Intent flowLaunch = pm.getLaunchIntentForPackage(JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            if (flowLaunch == null && isPackageInstalled(pm, JarvisAccessibilityService.PKG_GOOGLE_FLOW)) {
                flowLaunch = new Intent(Intent.ACTION_MAIN);
                flowLaunch.addCategory(Intent.CATEGORY_LAUNCHER);
                flowLaunch.setPackage(JarvisAccessibilityService.PKG_GOOGLE_FLOW);
            }
            if (flowLaunch == null) {
                return false;
            }
            try {
                // Keep any active project/composer screen intact on resume while ensuring Flow opens cleanly.
                flowLaunch.setFlags((flowLaunch.getFlags() & ~Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(flowLaunch);
                return true;
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        // Meta AI must be opened only as its installed native app. Never silently
        // send the user to Chrome when package detection or native launch fails.
        if ("meta_ai".equals(key) || "metaai".equals(key)) {
            String metaPackage = JarvisBridge.resolveInstalledMetaAiPackage(appContext);
            if (metaPackage.isEmpty()) {
                return false;
            }
            // Register the detected native app before inspecting or launching it.
            // Without this, Accessibility cannot recognize a first-run Meta AI window.
            JarvisAccessibilityService.ActionResult verified =
                JarvisAccessibilityService.confirmVerifiedTargetPackage(appContext, "meta_ai", metaPackage);
            if (!verified.ok) return false;
            Intent metaLaunch = pm.getLaunchIntentForPackage(metaPackage);
            if (metaLaunch == null) {
                // Some OEM/Android builds hide the package launch intent even though
                // the package is installed. Resolve its launcher activity explicitly.
                metaLaunch = new Intent(Intent.ACTION_MAIN);
                metaLaunch.addCategory(Intent.CATEGORY_LAUNCHER);
                metaLaunch.setPackage(metaPackage);
            }
            try {
                // Preserve the existing Meta AI conversation/viewer on Resume.
                metaLaunch.setFlags((metaLaunch.getFlags() & ~Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    | Intent.FLAG_ACTIVITY_NEW_TASK);
                // Permission/Activity transitions can briefly leave no active root.
                // Each attempt rechecks the approved foreground before launching.
                for (int attempt = 0; attempt < 5; attempt++) {
                    if (JarvisAccessibilityService.launchVerifiedMetaAi(appContext, metaLaunch, metaPackage)) {
                        return true;
                    }
                    if (Thread.currentThread().isInterrupted()) return false;
                    if (attempt < 4) {
                        try {
                            Thread.sleep(350L);
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            return false;
                        }
                    }
                }
                return false;
            } catch (RuntimeException ignored) {
                return false;
            }
        }

        if ("chatgpt".equals(key)) {
            // Consecutive scenes normally share the same conversation. Invoking
            // the launcher when ChatGPT is already visible can open a new chat.
            ActionOutcome already = inspectScreen("chatgpt");
            if (already.ok) return true;
            if (ChatGptClipboardActivity.hasClipboardFocusLease()) {
                return recoverChatGptForeground(8000L).ok;
            }
        }
        String pkg = resolveLaunchPackage(key);
        if (pkg != null && !pkg.isEmpty()) {
            try {
                Intent launch = pm.getLaunchIntentForPackage(pkg);
                if (launch != null) {
                    // ChatGPT must retain its existing conversation when resuming a response.
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    if ("chatgpt".equals(key)) {
                        launch.setFlags(launch.getFlags() & ~Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    } else {
                        launch.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                    }
                    appContext.startActivity(launch);
                    return true;
                }
            } catch (RuntimeException ignored) {
            }
        }

        String fallbackUrl = JarvisBridge.getFallbackUrlForTarget(key);
        if (fallbackUrl != null) {
            return launchUrl(fallbackUrl, key);
        }
        return false;
    }

    @Override
    public boolean launchUrl(String url, String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return false;
        if (url == null || !url.startsWith("https://")) {
            return false;
        }
        String normalizedTarget = targetAlias == null
            ? ""
            : targetAlias.trim().toLowerCase(Locale.ROOT);
        if ("meta_ai".equals(normalizedTarget) || "metaai".equals(normalizedTarget)) {
            // Explicitly prohibit Chrome/web fallback for Meta AI.
            return false;
        }
        PackageManager pm = appContext.getPackageManager();
        if (isGoogleFlowAlias(targetAlias)) {
            Intent flowLaunch = pm != null
                ? pm.getLaunchIntentForPackage(JarvisAccessibilityService.PKG_GOOGLE_FLOW)
                : null;
            if (flowLaunch == null) {
                // Never silently send Google Flow to Chrome; report native app unavailable.
                return false;
            }
            try {
                flowLaunch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
                appContext.startActivity(flowLaunch);
                return true;
            } catch (RuntimeException ignored) {
                return false;
            }
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            if (pm != null && pm.getLaunchIntentForPackage(JarvisAccessibilityService.PKG_CHROME) != null) {
                intent.setPackage(JarvisAccessibilityService.PKG_CHROME);
            }
            appContext.startActivity(intent);
            return true;
        } catch (ActivityNotFoundException | SecurityException e) {
            try {
                Intent generic = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                generic.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                appContext.startActivity(generic);
                return true;
            } catch (ActivityNotFoundException | SecurityException ignored) {
                return false;
            }
        }
    }

    @Override
    public ActionOutcome waitForForeground(String targetAlias, long timeoutMs) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        long deadline = SystemClock.elapsedRealtime() + Math.max(500L, timeoutMs);
        ActionOutcome last = ActionOutcome.error(
            "TARGET_APP_UNAVAILABLE",
            "Waiting for foreground app: " + targetAlias,
            ""
        );

        while (SystemClock.elapsedRealtime() <= deadline) {
            if (!isAccessibilityConnected()) {
                return ActionOutcome.error(
                    "SERVICE_DISCONNECTED",
                    "Accessibility Service disconnected while waiting for foreground.",
                    ""
                );
            }
            last = inspectScreen(targetAlias);
            if (last.ok) {
                // A successful package inspection during splash/Compose mounting
                // does not prove the actual native chat screen is ready.
                boolean nativeMeta="meta_ai".equalsIgnoreCase(targetAlias)
                    && "com.facebook.stella".equals(last.targetPackage);
                if (!nativeMeta || MetaAiViewerControls.chatComposer(last.elements)!=null
                    || MetaAiViewerControls.isViewer(last.elements)
                    || MetaAiSourcePolicy.isQuotaExhausted(last.elements)
                    || UiCheckHelper.containsLoginOrCaptcha(last.elements)
                    || !UiCheckHelper.detectBlockingErrorText(last.elements).isEmpty()
                    || UiCheckHelper.isGenerationStillInProgress(last.elements)) return last;
            }
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return ActionOutcome.error("INTERRUPTED", "Interrupted while waiting for app.", "");
            }
        }

        return ActionOutcome.error(
            "FOREGROUND_TIMEOUT",
            "Target app '" + targetAlias + "' did not reach foreground in time (" + last.detail + ").",
            last.targetPackage
        );
    }

    @Override
    public ActionOutcome recoverChatGptForeground(long timeoutMs) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome("chatgpt");
        ActionOutcome settled = waitForForeground("chatgpt", Math.min(1600L, timeoutMs));
        if (settled.ok || !isAccessibilityConnected()) return settled;
        ActionOutcome current = inspectScreen("chatgpt");
        if (current.ok) return current;
        // Do not interrupt another identifiable app or bypass login/safety checks.
        String active = current.targetPackage;
        if (!"TARGET_APP_UNAVAILABLE".equals(current.code)
            || (!active.isEmpty() && !active.equals(appContext.getPackageName()))) return current;
        // Only the app's own focused clipboard handoff can authorize a restore.
        // Opening Dashboard/Recents yourself is never a reason to pull you back.
        if (!ChatGptClipboardActivity.hasClipboardFocusLease()) return current;
        // Closing the isolated clipboard task restores the previous Android
        // task. Wait for that transition, never fire the ChatGPT launcher here:
        // its onNewIntent can replace the conversation with an empty home.
        return waitForForeground("chatgpt", Math.min(8000L, timeoutMs));
    }

    @Override
    public ActionOutcome inspectScreen(String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.ActionCallback callback = res -> {
            ref.set(res);
            latch.countDown();
        };
        if ("google_flow".equalsIgnoreCase(targetAlias)) {
            JarvisAccessibilityService.inspectFlowAutomationElements(appContext, callback);
        } else if ("meta_ai".equalsIgnoreCase(targetAlias)) {
            JarvisAccessibilityService.inspectNativeMetaAiAutomationElements(appContext,callback);
        } else {
            JarvisAccessibilityService.inspectVisibleElements(appContext, targetAlias, callback);
        }
        if (!awaitLatch(latch)) return awaitFailure();
        ActionOutcome outcome = convertResult(ref.get(), false);
        if (outcome.ok && "chatgpt".equalsIgnoreCase(targetAlias)) {
            ChatGptClipboardActivity.clearClipboardFocusLease();
        }
        return outcome;
    }

    @Override
    public ActionOutcome setText(
        String viewId,
        String contentDesc,
        String text,
        String inputText,
        String targetAlias
    ) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.setText(
            appContext,
            viewId,
            contentDesc,
            text,
            inputText,
            targetAlias,
            res -> {
                ref.set(res);
                latch.countDown();
            }
        );
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome click(
        String viewId,
        String contentDesc,
        String text,
        String targetAlias
    ) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.clickElement(
            appContext,
            viewId,
            contentDesc,
            text,
            targetAlias,
            res -> {
                ref.set(res);
                latch.countDown();
            }
        );
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome tapAt(float x, float y, String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.performSwipe(
            appContext, null, x, y, x, y, 100, targetAlias, res -> {
                ref.set(res);
                latch.countDown();
            }
        );
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome swipe(String direction, String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.performSwipe(
            appContext, direction, null, null, null, null, 350, targetAlias, result -> {
                ref.set(result);
                latch.countDown();
            }
        );
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome goBack(String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.goBack(appContext, targetAlias, res -> {
            ref.set(res);
            latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome scrollMetaAiToPreviousMessage(UiElementInfo reply) {
        final String target = "com.facebook.stella";
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(target);
        if (!MetaAiViewerControls.hasBounds(reply) || reply.top < 500)
            return ActionOutcome.error("META_AI_CHAT_BOUNDS_UNVERIFIED", "Reply viewport not verified.", target);
        // Keep the swipe inside the message area, away from the header, Reply field,
        // and system navigation. A short slow gesture avoids jumping to older turns.
        float x = (reply.left + reply.right) / 2f;
        float y = reply.top * .35f;
        float end = y + Math.min(420f, reply.top * .23f);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.performSwipe(appContext, null, x, y, x, end, 650, target, res -> {
            ref.set(res);
            latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome scrollMetaAiContainerBackward(UiElementInfo container, UiElementInfo reply) {
        final String target = "com.facebook.stella";
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(target);
        if (!MetaAiViewerControls.hasBounds(container) || !MetaAiViewerControls.hasBounds(reply)) {
            return scrollMetaAiToPreviousMessage(reply);
        }
        int safeBottom = Math.min(container.bottom, reply.top) - 24;
        int safeTop = Math.max(container.top + 48, 120);
        int height = safeBottom - safeTop;
        if (height < 240) {
            return scrollMetaAiToPreviousMessage(reply);
        }
        float x = (container.left + container.right) / 2f;
        float startY = safeTop + height * 0.25f;
        float endY = Math.min(safeBottom - 24f, startY + Math.min(480f, height * 0.45f));
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.performSwipe(appContext, null, x, startY, x, endY, 650, target, res -> {
            ref.set(res);
            latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        return convertResult(ref.get(), false);
    }

    @Override
    public ActionOutcome scrollMetaAiContainerForward(UiElementInfo container, UiElementInfo reply) {
        final String target = "com.facebook.stella";
        if(Thread.currentThread().isInterrupted())return cancelledOutcome(target);
        if(!MetaAiViewerControls.hasBounds(container)||!MetaAiViewerControls.hasBounds(reply))
            return ActionOutcome.error("META_AI_CHAT_BOUNDS_UNVERIFIED","Verified conversation viewport required.",target);
        int top=Math.max(container.top+48,120);
        int bottom=Math.min(container.bottom,reply.top)-24;
        int height=bottom-top;
        if(height<320)return ActionOutcome.error("META_AI_CHAT_BOUNDS_UNVERIFIED","Not enough chat area.",target);
        float x=(container.left+container.right)/2f;
        float start=top+height*.70f;
        float end=start-Math.min(360f,height*.30f);
        final CountDownLatch latch=new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref=new AtomicReference<>();
        JarvisAccessibilityService.performSwipe(appContext,null,x,start,x,end,750,target,res->{
            ref.set(res);
            latch.countDown();
        });
        if(!awaitLatch(latch))return awaitFailure();
        return convertResult(ref.get(),false);
    }

    @Override
    public ActionOutcome scroll(String direction, String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        String normalized = direction == null ? "forward" : direction.trim().toLowerCase(Locale.ROOT);
        if (!"forward".equals(normalized) && !"backward".equals(normalized)) {
            return ActionOutcome.error(
                "INVALID_ARGUMENT",
                "Scroll direction must be 'forward' or 'backward'.",
                targetAlias
            );
        }

        // Prefer a real screen gesture. AccessibilityNodeInfo.performAction() can
        // return true merely because a container accepted the request, even when
        // a WebView does not visibly move. A swipe works with more app/WebView UIs.
        final CountDownLatch gestureLatch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> gestureRef = new AtomicReference<>();
        String swipeDirection = "backward".equals(normalized) ? "down" : "up";
        JarvisAccessibilityService.performSwipe(
            appContext,
            swipeDirection,
            null,
            null,
            null,
            null,
            450,
            targetAlias,
            result -> {
                gestureRef.set(result);
                gestureLatch.countDown();
            }
        );
        if (!awaitLatch(gestureLatch)) return awaitFailure();
        ActionOutcome gestureResult = convertResult(gestureRef.get(), false);
        if (gestureResult.ok) {
            return ActionOutcome.success(
                "Scroll gesture dispatched to the active target app (" + swipeDirection + ").",
                gestureResult.targetPackage
            );
        }
        return ActionOutcome.error(
            "SCROLL_GESTURE_FAILED",
            "JARVIS could not dispatch the scroll gesture: " + gestureResult.detail,
            gestureResult.targetPackage
        );
    }

    @Override
    public ActionOutcome captureVisibleResponse(String targetAlias) {
        if (Thread.currentThread().isInterrupted()) return cancelledOutcome(targetAlias);
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicReference<JarvisAccessibilityService.ActionResult> ref = new AtomicReference<>();
        JarvisAccessibilityService.readApprovedResponseText(appContext, targetAlias, res -> {
            ref.set(res);
            latch.countDown();
        });
        if (!awaitLatch(latch)) return awaitFailure();
        ActionOutcome result = convertResult(ref.get(), true);
        if ("chatgpt".equalsIgnoreCase(targetAlias)
            && ChatGptClipboardActivity.hasClipboardFocusLease()
            && !Thread.currentThread().isInterrupted()) {
            // The copied content remains usable even if focus takes time.
            // Let Android finish the clipboard task and restore the existing
            // conversation before the next scroll or scene launch.
            waitForForeground("chatgpt", 5000L);
        }
        return result;
    }

    @Override
    public String getVerifiedPackage(String targetAlias) {
        String existing = JarvisAccessibilityService.getVerifiedTargetPackage(appContext, targetAlias);
        if (!existing.isEmpty()) {
            return existing;
        }
        String key = targetAlias == null ? "" : targetAlias.trim().toLowerCase(Locale.ROOT);
        if (isGoogleFlowAlias(key)) {
            PackageManager pm = appContext.getPackageManager();
            if (isPackageInstalled(pm, JarvisAccessibilityService.PKG_GOOGLE_FLOW)) {
                return JarvisAccessibilityService.PKG_GOOGLE_FLOW;
            }
            return "";
        }
        if ("meta_ai".equals(key) || "metaai".equals(key)) {
            String resolved = JarvisBridge.resolveInstalledMetaAiPackage(appContext);
            if (!resolved.isEmpty()) {
                JarvisAccessibilityService.confirmVerifiedTargetPackage(appContext, "meta_ai", resolved);
                return resolved;
            }
        }
        return "";
    }

    private static boolean isPackageInstalled(PackageManager pm, String packageName) {
        if (pm == null || packageName == null || packageName.isEmpty()) {
            return false;
        }
        try {
            if (pm.getLaunchIntentForPackage(packageName) != null) {
                return true;
            }
            pm.getPackageInfo(packageName, 0);
            return true;
        } catch (PackageManager.NameNotFoundException ignored) {
            return false;
        } catch (RuntimeException ignored) {
            return false;
        }
    }

    private String resolveLaunchPackage(String key) {
        if ("chatgpt".equals(key)) {
            return JarvisAccessibilityService.PKG_CHATGPT;
        }
        if ("chrome".equals(key)) {
            return JarvisAccessibilityService.PKG_CHROME;
        }
        if (isGoogleFlowAlias(key)) {
            // Flow is a native-app-only target. Never route this alias to Chrome.
            return JarvisAccessibilityService.PKG_GOOGLE_FLOW;
        }
        if ("meta_ai".equals(key) || "metaai".equals(key)) {
            String resolved = JarvisBridge.resolveInstalledMetaAiPackage(appContext);
            if (!resolved.isEmpty()) {
                String existing = JarvisAccessibilityService.getVerifiedTargetPackage(appContext, "meta_ai");
                if (!resolved.equals(existing)) {
                    JarvisAccessibilityService.confirmVerifiedTargetPackage(appContext, "meta_ai", resolved);
                }
                return resolved;
            }
            // Return null so launchApp("meta_ai") opens META_AI_URL in Chrome rather than
            // foregrounding Chrome on an unrelated previous tab.
            return null;
        }
        if ("vn_editor".equals(key) || "vn".equals(key)) {
            return JarvisAccessibilityService.getVerifiedTargetPackage(appContext, "vn_editor");
        }
        return null;
    }

    private static boolean isGoogleFlowAlias(String alias) {
        if (alias == null) return false;
        String key = alias.trim().toLowerCase(Locale.ROOT);
        return "google_flow".equals(key) || "flow".equals(key);
    }

    private static ActionOutcome cancelledOutcome(String targetAlias) {
        return ActionOutcome.error(
            "CANCELLED",
            "Accessibility operation cancelled before dispatch.",
            targetAlias
        );
    }

    private static boolean awaitLatch(CountDownLatch latch) {
        try {
            return latch.await(IPC_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static ActionOutcome awaitFailure() {
        boolean cancelled = Thread.currentThread().isInterrupted();
        return ActionOutcome.error(
            cancelled ? "CANCELLED" : "TIMEOUT",
            cancelled
                ? "Accessibility operation cancelled by JARVIS."
                : "Accessibility operation timed out.",
            ""
        );
    }

    private static ActionOutcome convertResult(
        JarvisAccessibilityService.ActionResult raw,
        boolean expectCapturedText
    ) {
        if (raw == null) {
            return ActionOutcome.error("TIMEOUT", "Accessibility operation timed out.", "");
        }
        if (!raw.ok) {
            if (expectCapturedText && raw.code == JarvisAccessibilityService.ResultCode.EMPTY_RESPONSE) {
                return ActionOutcome.captureFailure(
                    raw.code.name(),
                    raw.detail,
                    raw.targetPackage,
                    raw.responseSegments,
                    raw.captureScreenWidth,
                    raw.captureScreenHeight,
                    raw.captureComposerTopY,
                    raw.capturePendingOnly,
                    raw.captureUserPromptOnly
                );
            }
            return ActionOutcome.error(
                raw.code != null ? raw.code.name() : "ACTION_FAILED",
                raw.detail,
                raw.targetPackage
            );
        }
        if (expectCapturedText) {
            return ActionOutcome.capture(
                raw.detail,
                raw.targetPackage,
                raw.capturedText,
                raw.responseSegments,
                raw.captureScreenWidth,
                raw.captureScreenHeight,
                raw.captureComposerTopY
            );
        }
        if (raw.elements != null) {
            return ActionOutcome.inspection(raw.detail, raw.targetPackage, toElementsList(raw.elements));
        }
        return ActionOutcome.success(raw.detail, raw.targetPackage);
    }

    static List<UiElementInfo> toElementsList(JSONArray arr) {
        List<UiElementInfo> list = new ArrayList<>();
        if (arr == null) {
            return list;
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject obj = arr.optJSONObject(i);
            if (obj == null) {
                continue;
            }
            list.add(new UiElementInfo(
                obj.optString("viewId", ""),
                obj.optString("className", ""),
                obj.optString("contentDesc", ""),
                obj.optString("text", ""),
                obj.optString("hintText", ""),
                obj.optBoolean("clickable", false),
                obj.optBoolean("editable", false),
                obj.optBoolean("scrollable", false),
                obj.optBoolean("enabled", true),
                obj.optInt("left", 0),
                obj.optInt("top", 0),
                obj.optInt("right", 0),
                obj.optInt("bottom", 0),
                obj.optBoolean("canScrollForward", false),
                FlowPromptReadback.fromJson(obj), obj.optBoolean("flowSelected", false),
                obj.optBoolean("flowChecked", false), obj.optString("flowControlState", ""),
                MetaAiMessageReadback.fromJson(obj), obj.optBoolean("metaAiComposerHasText",false),
                obj.optBoolean("metaAiFocusedEditor",false)
            ));
        }
        return list;
    }
}

