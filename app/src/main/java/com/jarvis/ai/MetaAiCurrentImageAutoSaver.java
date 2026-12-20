package com.jarvis.ai;

import android.content.Context;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Saves the image that is already visible in the foreground Meta AI screen.
 * It never submits another prompt: it locates the current Download/Save control,
 * snapshots MediaStore, clicks once, then imports and verifies only newly created images.
 */
public final class MetaAiCurrentImageAutoSaver {

    public static final class Result {
        public final boolean ok;
        public final String code;
        public final String detail;
        public final int importedCount;

        private Result(boolean ok, String code, String detail, int importedCount) {
            this.ok = ok;
            this.code = code != null ? code : "";
            this.detail = detail != null ? detail : "";
            this.importedCount = importedCount;
        }

        static Result success(String detail, int count) {
            return new Result(true, "META_AI_IMAGE_AUTOSAVED", detail, count);
        }

        static Result waiting(String code, String detail) {
            return new Result(false, code, detail, 0);
        }

        static Result error(String code, String detail) {
            return new Result(false, code, detail, 0);
        }
    }

    private final Context context;
    private final AutomationDriver driver;
    private final ProjectRepository repository;
    private final ArtifactVerifier verifier;

    public MetaAiCurrentImageAutoSaver(Context context, AutomationDriver driver) {
        if (context == null || driver == null) {
            throw new IllegalArgumentException("Context and Accessibility driver are required.");
        }
        this.context = context.getApplicationContext();
        this.driver = driver;
        this.repository = JarvisAgentRuntime.getInstance(context).getProjectRepository();
        this.verifier = new ArtifactVerifier();
    }

    static UiElementInfo findGeneratedImagePreview(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo best = null;
        long bestArea = 0L;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable) continue;
            String cls = el.className == null ? "" : el.className.toLowerCase(java.util.Locale.ROOT);
            String identity = ((el.contentDesc == null ? "" : el.contentDesc) + " "
                + (el.text == null ? "" : el.text) + " "
                + (el.viewId == null ? "" : el.viewId)).toLowerCase(java.util.Locale.ROOT);
            if (identity.contains("share") || identity.contains("profile")
                || identity.contains("avatar") || identity.contains("send")
                || identity.contains("download") || identity.contains("close")) continue;
            boolean imageView = cls.contains("imageview");
            boolean describedImage = identity.contains("generated image")
                || identity.contains("generated result")
                || identity.contains("image preview") || identity.contains("photo preview")
                || identity.contains("generated photo");
            long width = Math.max(0, el.right - el.left);
            long height = Math.max(0, el.bottom - el.top);
            long area = width * height;
            if ((imageView || describedImage) && (area > bestArea || (best == null && describedImage))) {
                best = el;
                bestArea = Math.max(bestArea, area);
            }
            // Some Meta AI builds render the image inside a large, unlabeled clickable web/compose card.
            if (el.clickable && area > bestArea && area >= 180000L
                && width >= 280L && height >= 280L
                && el.top > 100 && el.bottom > el.top) {
                best = el;
                bestArea = area;
            }
        }
        return best;
    }

    /**
     * Meta AI's full-screen image viewer may expose the Share control to Accessibility
     * while its neighboring icon-only Download control has no label/node. Use Share
     * strictly as a positional anchor; never click it. The Download icon is immediately
     * to its left on the viewer toolbar.
     */
    static UiElementInfo findTopToolbarShareAnchor(List<UiElementInfo> elements) {
        if (elements == null) return null;
        UiElementInfo best = null;
        for (UiElementInfo el : elements) {
            if (el == null || !el.enabled || el.editable) continue;
            String identity = ((el.contentDesc == null ? "" : el.contentDesc) + " "
                + (el.text == null ? "" : el.text) + " "
                + (el.viewId == null ? "" : el.viewId)).toLowerCase(java.util.Locale.ROOT);
            if (!identity.contains("share")) continue;
            int width = el.right - el.left;
            int height = el.bottom - el.top;
            // Meta AI exposes toolbar icon hit-targets at compact sizes on some
            // Android builds (often 24–48 px), not the 60x35 px assumed earlier.
            // Accept any sane, non-empty top-toolbar Share bounds; never click this node.
            if (width < 18 || height < 18 || el.top < 0 || el.top > 520
                || el.left < 0 || el.right <= el.left || el.bottom <= el.top) continue;
            if (best == null || el.left > best.left) best = el;
        }
        return best;
    }

    public Result execute(String projectId) {
        MediaPermissionHelper.PermissionStatus permission =
            MediaPermissionHelper.checkMediaPermission(context);
        if (permission != MediaPermissionHelper.PermissionStatus.FULL_GRANTED) {
            return Result.waiting(
                permission == MediaPermissionHelper.PermissionStatus.PARTIAL_USER_SELECTED
                    ? "MEDIA_PERMISSION_PARTIAL"
                    : "MEDIA_PERMISSION_REQUIRED",
                "Meta AI image को JARVIS में सुरक्षित करने के लिए Photos/Images की पूर्ण अनुमति चाहिए।"
            );
        }

        if (!driver.isAccessibilityRegistered() || !driver.isAccessibilityConnected()) {
            return Result.waiting(
                "ACCESSIBILITY_DISCONNECTED",
                "JARVIS Accessibility Service चालू और connected होना चाहिए।"
            );
        }

        String expectedPackage = driver.getVerifiedPackage("meta_ai");
        boolean useNativeApp = expectedPackage != null
            && !expectedPackage.trim().isEmpty()
            && !JarvisAccessibilityService.PKG_CHROME.equals(expectedPackage.trim());
        boolean launched = useNativeApp
            ? driver.launchApp("meta_ai")
            : driver.launchUrl(MetaAiStepAutomation.META_AI_URL, "meta_ai");
        if (!launched) {
            return Result.waiting(
                "META_AI_LAUNCH_FAILED",
                "Meta AI (app/Chrome) दोबारा foreground में नहीं लाया जा सका।"
            );
        }
        ActionOutcome screen = driver.waitForForeground("meta_ai", 8000L);
        if (!screen.ok) {
            return Result.waiting(
                "META_AI_SCREEN_UNAVAILABLE",
                "Meta AI की मौजूदा image conversation foreground में नहीं आई: " + screen.detail
            );
        }
        if (UiCheckHelper.isWrongForegroundForMetaAi(screen.targetPackage)
            || !UiCheckHelper.isVerifiedMetaAiScreen(screen.targetPackage, screen.elements)) {
            return Result.waiting(
                "META_AI_NOT_FOREGROUND",
                "Meta AI की image screen foreground में नहीं है ("
                    + (screen.targetPackage != null ? screen.targetPackage : "unknown")
                    + ")। Meta AI image वाली स्क्रीन सामने रखें।"
            );
        }

        UiElementInfo downloadButton = MetaAiStepAutomation.findDownloadButton(screen.elements);
        MediaStoreImageScanner.MediaScanner scanner =
            MediaStoreImageScanner.createAndroidScanner(context, 300L);
        MediaStoreImageScanner.MediaBaseline baseline = scanner.captureBaseline();
        boolean downloadTappedByCoordinate = false;

        // In Meta AI's full-screen viewer, Download can be an unlabeled icon while
        // Share remains accessible. Anchor to Share's bounds and tap the neighboring
        // Download icon to its left; never click the Share element itself.
        if (downloadButton == null) {
            UiElementInfo shareAnchor = findTopToolbarShareAnchor(screen.elements);
            if (shareAnchor != null) {
                float shareWidth = shareAnchor.right - shareAnchor.left;
                float downloadX = shareAnchor.left - (shareWidth * 0.90f);
                float downloadY = (shareAnchor.top + shareAnchor.bottom) / 2.0f;
                ActionOutcome toolbarTap = driver.tapAt(downloadX, downloadY, "meta_ai");
                if (toolbarTap.ok) {
                    downloadTappedByCoordinate = true;
                }
            }
        }

        // If this is not the full-screen viewer, open only a confidently identified
        // generated-image preview, then inspect the revealed action toolbar.
        if (downloadButton == null && !downloadTappedByCoordinate) {
            UiElementInfo imagePreview = findGeneratedImagePreview(screen.elements);
            if (imagePreview == null) {
                return Result.waiting(
                    "IMAGE_PREVIEW_NOT_FOUND",
                    "Meta AI स्क्रीन पर टैप करने योग्य generated image preview नहीं मिला।"
                );
            }
            float centerX = (imagePreview.left + imagePreview.right) / 2.0f;
            float centerY = (imagePreview.top + imagePreview.bottom) / 2.0f;
            ActionOutcome imageTap = (imagePreview.right > imagePreview.left
                && imagePreview.bottom > imagePreview.top)
                ? driver.tapAt(centerX, centerY, "meta_ai")
                : driver.click(
                    imagePreview.viewId,
                    imagePreview.contentDesc,
                    imagePreview.text,
                    "meta_ai"
                );
            if (!imageTap.ok) {
                return Result.waiting(
                    "IMAGE_PREVIEW_TAP_FAILED",
                    "Meta AI generated image खोलने के लिए टैप नहीं हो सका: " + imageTap.detail
                );
            }

            // Give the image viewer/action toolbar time to appear, then re-inspect.
            long deadline = android.os.SystemClock.elapsedRealtime() + 2500L;
            do {
                try {
                    Thread.sleep(300L);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    return Result.waiting("IMAGE_ACTIONS_INTERRUPTED", "Image actions खुलने से पहले प्रक्रिया रुक गई।");
                }
                ActionOutcome refreshed = driver.inspectScreen("meta_ai");
                if (refreshed.ok) {
                    downloadButton = MetaAiStepAutomation.findDownloadButton(refreshed.elements);
                    if (downloadButton != null) {
                        break;
                    }
                }
            } while (android.os.SystemClock.elapsedRealtime() < deadline);
        }

        if (downloadButton == null && !downloadTappedByCoordinate) {
            return Result.waiting(
                "DOWNLOAD_UI_NOT_FOUND",
                "Meta AI में Download control का सुरक्षित selector या Share-toolbar anchor नहीं मिला। Share बटन नहीं दबाया गया।"
            );
        }

        if (!downloadTappedByCoordinate) {
            ActionOutcome clicked = driver.click(
                downloadButton.viewId,
                downloadButton.contentDesc,
                downloadButton.text,
                "meta_ai"
            );
            if (!clicked.ok) {
                return Result.waiting(
                    "DOWNLOAD_CLICK_FAILED",
                    "Meta AI Download/Save control पर क्लिक नहीं हो सका: " + clicked.detail
                );
            }
        }

        List<MediaStoreImageScanner.DiscoveredImage> discovered =
            scanner.findNewImagesSince(baseline, 45000L);
        MediaStoreImageScanner.FilterOutcome filterOutcome =
            MediaStoreImageScanner.filterNewMediaEntriesWithSummary(discovered, baseline, "Images,Downloads,Files");
        List<MediaStoreImageScanner.DiscoveredImage> fresh = filterOutcome.accepted;
        if (fresh.isEmpty()) {
            MediaStoreImageScanner.MediaScanSummary summary = scanner.getLastScanSummary();
            String diagSummary = summary != null ? summary.toSummaryString() : filterOutcome.summary.toSummaryString();
            return Result.waiting(
                "MEDIASTORE_NEW_IMAGE_NOT_FOUND",
                "Download action के बाद 45 सेकंड में Gallery/MediaStore में नई image नहीं मिली (" + diagSummary + ")।"
            );
        }

        List<ImageArtifactImporter.ImageImportCandidate> candidates = new ArrayList<>();
        for (int i = 0; i < fresh.size(); i++) {
            MediaStoreImageScanner.DiscoveredImage image = fresh.get(i);
            String name = image.displayName != null && !image.displayName.trim().isEmpty()
                ? image.displayName.trim()
                : "meta_ai_image_" + System.currentTimeMillis() + "_" + (i + 1) + ".png";
            candidates.add(new ImageArtifactImporter.ImageImportCandidate(
                image.uri,
                name,
                ImageArtifactImporter.SOURCE_MEDIASTORE_AUTOSAVE,
                image.mediaStoreId,
                image.dateAddedSec,
                image.streamSupplier,
                image.updatedExistingRow,
                image.volumeName
            ));
        }

        ImageArtifactImporter importer = new ImageArtifactImporter(context, repository, verifier);
        ImageArtifactImporter.ImportBatchResult imported =
            importer.importAndVerifyImages(
                projectId == null || projectId.trim().isEmpty()
                    ? ProjectRepository.DEFAULT_PROJECT_ID
                    : projectId.trim(),
                candidates
            );
        if (imported.updated && imported.importedCount > 0) {
            return Result.success(
                "Meta AI से " + imported.importedCount
                    + " नई image JARVIS project में सेव हुई और decode/SHA-256 से verify हुई।",
                imported.importedCount
            );
        }
        return Result.error(
            "IMAGE_IMPORT_VERIFICATION_FAILED",
            imported.failureNotes != null && !imported.failureNotes.isEmpty()
                ? imported.failureNotes
                : "नई image JARVIS project में verify होकर सेव नहीं हुई।"
        );
    }
}
