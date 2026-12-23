package com.jarvis.ai;

import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.UiCheckHelper.PickerTab;
import com.jarvis.ai.UiCheckHelper.SceneImageMatchResult;
import java.util.List;
import java.util.Locale;

/**
 * Multi-strategy automatic scene image locator for Android 16 Google Photo Picker
 * (com.google.android.photopicker), media module, and DocumentsUI (com.google.android.documentsui).
 *
 * Explicit navigation states:
 *   PHOTOS_GRID -> COLLECTIONS_ROOT -> FROM_THIS_DEVICE -> DEVICE_FOLDERS -> PROJECT_FOLDER
 *   -> IMAGE_SELECTION -> (Attachment verification in GoogleFlowStepAutomation)
 *
 * Never picks the first, newest, or random gallery image. Verifies every UI transition and uses a
 * no-progress watchdog to pivot automatically across safe strategies instead of stalling idle.
 */
final class FlowPhotoPickerNavigator {

    interface StatusCallback {
        void onUpdate(
            String currentTab,
            String searchStrategy,
            int matchedThumbnailCount,
            int deduplicatedCandidateCount,
            String matchMethod,
            String currentAction,
            String nextAutomaticAction,
            String foregroundPkg
        );

        default void onExtendedDiagnostics(
            String actualPickerScreen,
            String searchSubmissionStatus,
            String keyboardState,
            String collectionVisibility
        ) {
        }

        default void onCollectionsDiagnostics(
            String collectionsRootDetected,
            String fromThisDeviceDetected,
            String folderNavigationStatus,
            String visibleAlbumNames,
            int duplicateCandidateCount,
            String lastSuccessfulUiTransition,
            long idleTimeMs,
            String watchdogRecoveryStatus
        ) {
        }

        default void onPickerIdentityDiagnostics(
            String folderIdentity,
            String expectedMediaStoreInventory,
            String thumbnailBounds,
            String visualMatchScore,
            String selectionEvidence,
            String clickResult
        ) {
        }
    }

    static final class PickAttemptResult {
        final boolean found;
        final UiElementInfo element;
        final String matchMethod;
        final String strategyUsed;
        final String pickerTab;
        final int matchedCount;
        final int dedupedCount;
        final boolean distinctDuplicates;
        final ActionOutcome latestPickerScreen;
        final String detail;
        final String actualPickerScreen;
        final String searchSubmissionStatus;
        final String keyboardState;
        final String collectionVisibility;
        final String collectionsRootDetected;
        final String fromThisDeviceDetected;
        final String folderNavigationStatus;
        final String visibleAlbumNames;
        final int duplicateCandidateCount;
        final String lastSuccessfulUiTransition;
        final long idleTimeMs;
        final String watchdogRecoveryStatus;
        final String folderIdentity;
        final String expectedMediaStoreInventory;
        final String thumbnailBounds;
        final String visualMatchScore;
        final String selectionEvidence;
        final String clickResult;

        PickAttemptResult(
            boolean found,
            UiElementInfo element,
            String matchMethod,
            String strategyUsed,
            String pickerTab,
            int matchedCount,
            int dedupedCount,
            boolean distinctDuplicates,
            ActionOutcome latestPickerScreen,
            String detail
        ) {
            this(found, element, matchMethod, strategyUsed, pickerTab, matchedCount, dedupedCount,
                distinctDuplicates, latestPickerScreen, detail,
                "", "", "", "",
                "", "", "", "", 0, "", 0L, "",
                "", "", "", "", "", "");
        }

        PickAttemptResult(
            boolean found,
            UiElementInfo element,
            String matchMethod,
            String strategyUsed,
            String pickerTab,
            int matchedCount,
            int dedupedCount,
            boolean distinctDuplicates,
            ActionOutcome latestPickerScreen,
            String detail,
            String actualPickerScreen,
            String searchSubmissionStatus,
            String keyboardState,
            String collectionVisibility,
            String collectionsRootDetected,
            String fromThisDeviceDetected,
            String folderNavigationStatus,
            String visibleAlbumNames,
            int duplicateCandidateCount,
            String lastSuccessfulUiTransition,
            long idleTimeMs,
            String watchdogRecoveryStatus
        ) {
            this(found, element, matchMethod, strategyUsed, pickerTab, matchedCount, dedupedCount,
                distinctDuplicates, latestPickerScreen, detail,
                actualPickerScreen, searchSubmissionStatus, keyboardState, collectionVisibility,
                collectionsRootDetected, fromThisDeviceDetected, folderNavigationStatus, visibleAlbumNames,
                duplicateCandidateCount, lastSuccessfulUiTransition, idleTimeMs, watchdogRecoveryStatus,
                "", "", "", "", "", "");
        }

        PickAttemptResult(
            boolean found,
            UiElementInfo element,
            String matchMethod,
            String strategyUsed,
            String pickerTab,
            int matchedCount,
            int dedupedCount,
            boolean distinctDuplicates,
            ActionOutcome latestPickerScreen,
            String detail,
            String actualPickerScreen,
            String searchSubmissionStatus,
            String keyboardState,
            String collectionVisibility,
            String collectionsRootDetected,
            String fromThisDeviceDetected,
            String folderNavigationStatus,
            String visibleAlbumNames,
            int duplicateCandidateCount,
            String lastSuccessfulUiTransition,
            long idleTimeMs,
            String watchdogRecoveryStatus,
            String folderIdentity,
            String expectedMediaStoreInventory,
            String thumbnailBounds,
            String visualMatchScore,
            String selectionEvidence,
            String clickResult
        ) {
            this.found = found;
            this.element = element;
            this.matchMethod = matchMethod != null ? matchMethod : "";
            this.strategyUsed = strategyUsed != null ? strategyUsed : "";
            this.pickerTab = pickerTab != null ? pickerTab : "";
            this.matchedCount = matchedCount;
            this.dedupedCount = dedupedCount;
            this.distinctDuplicates = distinctDuplicates;
            this.latestPickerScreen = latestPickerScreen;
            this.detail = detail != null ? detail : "";
            this.actualPickerScreen = actualPickerScreen != null ? actualPickerScreen : "";
            this.searchSubmissionStatus = searchSubmissionStatus != null ? searchSubmissionStatus : "";
            this.keyboardState = keyboardState != null ? keyboardState : "";
            this.collectionVisibility = collectionVisibility != null ? collectionVisibility : "";
            this.collectionsRootDetected = collectionsRootDetected != null ? collectionsRootDetected : "";
            this.fromThisDeviceDetected = fromThisDeviceDetected != null ? fromThisDeviceDetected : "";
            this.folderNavigationStatus = folderNavigationStatus != null ? folderNavigationStatus : "";
            this.visibleAlbumNames = visibleAlbumNames != null ? visibleAlbumNames : "";
            this.duplicateCandidateCount = duplicateCandidateCount;
            this.lastSuccessfulUiTransition = lastSuccessfulUiTransition != null ? lastSuccessfulUiTransition : "";
            this.idleTimeMs = idleTimeMs;
            this.watchdogRecoveryStatus = watchdogRecoveryStatus != null ? watchdogRecoveryStatus : "";
            this.folderIdentity = folderIdentity != null ? folderIdentity : "";
            this.expectedMediaStoreInventory = expectedMediaStoreInventory != null ? expectedMediaStoreInventory : "";
            this.thumbnailBounds = thumbnailBounds != null ? thumbnailBounds : "";
            this.visualMatchScore = visualMatchScore != null ? visualMatchScore : "";
            this.selectionEvidence = selectionEvidence != null ? selectionEvidence : "";
            this.clickResult = clickResult != null ? clickResult : "";
        }
    }

    private static final int MAX_COLLECTIONS_SCROLLS = 3;
    private static final int MAX_DEVICE_FOLDER_SCROLLS = 4;
    private static final int MAX_VISUAL_CARD_PROBES = 3;

    interface FolderInventoryVerifier {
        boolean isVerifiedSingleton(String expectedDisplayName, String projectFolder);
    }

    private final AutomationDriver driver;
    private final FolderInventoryVerifier inventoryVerifier;
    private final long pollIntervalMs;
    private final long transitionTimeoutMs;

    private String lastActualPickerScreen = "UNKNOWN";
    private String lastSearchSubmissionStatus = "";
    private String lastKeyboardState = "UNKNOWN";
    private String lastCollectionVisibility = "UNKNOWN";
    private String lastCollectionsRootDetected = "";
    private String lastFromThisDeviceDetected = "";
    private String lastFolderNavigationStatus = "";
    private String lastVisibleAlbumNames = "";
    private int lastDuplicateCandidateCount = 0;
    private String lastSuccessfulUiTransition = "";
    private String lastWatchdogRecoveryStatus = "OK";
    private String lastWatchdogFingerprint = "";
    private long lastSuccessfulTransitionAtMs = 0L;
    private long lastIdleTimeMs = 0L;
    private int watchdogRecoveryCount = 0;
    private String activeProjectFolderName = "";
    private String activeFallbackJpegRef = "";
    private GoogleFlowImageHandoff.FolderInventoryResult activeFolderInventory = null;
    private boolean verifiedInsideProjectFolder = false;
    private String lastFolderIdentity = "";
    private String lastExpectedMediaStoreInventory = "";
    private String lastThumbnailBounds = "";
    private String lastVisualMatchScore = "";
    private String lastSelectionEvidence = "";
    private String lastClickResult = "";

    FlowPhotoPickerNavigator(
        AutomationDriver driver,
        long pollIntervalMs,
        long transitionTimeoutMs
    ) {
        this(driver, pollIntervalMs, transitionTimeoutMs, (name, folder) -> false);
    }

    FlowPhotoPickerNavigator(AutomationDriver driver, long pollIntervalMs, long transitionTimeoutMs,
        FolderInventoryVerifier inventoryVerifier) {
        this.driver = driver;
        this.inventoryVerifier = inventoryVerifier;
        this.pollIntervalMs = Math.max(10L, pollIntervalMs);
        this.transitionTimeoutMs = Math.max(200L, transitionTimeoutMs);
    }

    String getLastClickResult() {
        return lastClickResult;
    }

    PickAttemptResult locateExactSceneImage(
        ActionOutcome initialPicker,
        int sceneNumber,
        String expectedDisplayName,
        String projectFolderName,
        String sourceImagePath,
        String sourceSha256,
        StatusCallback callback
    ) {
        return locateExactSceneImage(
            initialPicker, sceneNumber, expectedDisplayName, projectFolderName,
            sourceImagePath, sourceSha256, "", null, callback
        );
    }

    PickAttemptResult locateExactSceneImage(
        ActionOutcome initialPicker,
        int sceneNumber,
        String expectedDisplayName,
        String projectFolderName,
        String sourceImagePath,
        String sourceSha256,
        String fallbackJpegRef,
        GoogleFlowImageHandoff.FolderInventoryResult folderInventory,
        StatusCallback callback
    ) {
        activeProjectFolderName = projectFolderName != null ? projectFolderName : "";
        activeFallbackJpegRef = fallbackJpegRef != null ? fallbackJpegRef : "";
        activeFolderInventory = folderInventory;
        verifiedInsideProjectFolder = false;
        lastFolderIdentity = "";
        lastExpectedMediaStoreInventory = folderInventory != null ? folderInventory.toSummaryString() : "UNAVAILABLE";
        lastThumbnailBounds = "";
        lastVisualMatchScore = "";
        lastSelectionEvidence = "";
        lastClickResult = "";
        lastActualPickerScreen = "UNKNOWN";
        lastSearchSubmissionStatus = "";
        lastKeyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";
        lastCollectionVisibility = "UNKNOWN";
        lastCollectionsRootDetected = "";
        lastFromThisDeviceDetected = "";
        lastFolderNavigationStatus = "";
        lastVisibleAlbumNames = "";
        lastDuplicateCandidateCount = 0;
        lastSuccessfulUiTransition = "";
        lastWatchdogRecoveryStatus = "OK";
        lastWatchdogFingerprint = "";
        lastSuccessfulTransitionAtMs = System.currentTimeMillis();
        lastIdleTimeMs = 0L;
        watchdogRecoveryCount = 0;
        emitIdentityDiag(callback);

        ActionOutcome picker = initialPicker;
        if (picker == null || !picker.ok) {
            return buildFail("INIT", "UNKNOWN", 0, 0, false, picker, "Picker unavailable.");
        }

        picker = waitForPickerContent(picker);
        recordTransition(picker, "PICKER_OPENED", callback);
        PickerTab currentTab = UiCheckHelper.detectPickerCurrentTab(
            picker.elements, picker.targetPackage, activeProjectFolderName
        );
        updateScreenDiagnostics(picker, callback);

        // If already in DocumentsUI, go straight to exact folder/file navigation.
        if (currentTab == PickerTab.DOCUMENTS_UI) {
            return runStrategyCDocumentsUi(
                picker, sceneNumber, expectedDisplayName, activeProjectFolderName, sourceImagePath, sourceSha256, callback
            );
        }

        // If already inside PROJECT_FOLDER on resume, inspect it directly first!
        if (currentTab == PickerTab.PROJECT_FOLDER) {
            verifiedInsideProjectFolder = true;
            lastFolderIdentity = formatFolderIdentity(activeProjectFolderName);
            lastActualPickerScreen = driver.isKeyboardVisible() ? "PROJECT_FOLDER_KEYBOARD_OPEN" : "PROJECT_FOLDER";
            lastFolderNavigationStatus = "IN_PROJECT_FOLDER";
            emitExtended(callback);
            emitCollectionsDiag(callback);
            emitIdentityDiag(callback);
            PickAttemptResult directProj = searchInsideCurrentGrid(
                picker, "STRATEGY_B_PROJECT_FOLDER", PickerTab.PROJECT_FOLDER,
                sceneNumber, expectedDisplayName, sourceImagePath, sourceSha256, 2, callback
            );
            if (directProj.found) return directProj;
        }

        // === STEP 0: Recover from stale Search / Empty Search / Overflow Menu / Open Keyboard ===
        if (currentTab == PickerTab.SEARCH_EMPTY
            || currentTab == PickerTab.SEARCH
            || currentTab == PickerTab.OVERFLOW_MENU
            || driver.isKeyboardVisible()) {
            emit(callback, currentTab.name(), "RECOVERY_EXIT_STALE_SEARCH", 0, 0, "",
                "EXITING_STALE_PICKER_OVERLAY", "Close keyboard and return to Photo Picker root", picker.targetPackage);
            picker = dismissKeyboardAndExitSearch(picker, callback);
            picker = waitForPickerContent(picker);
            currentTab = UiCheckHelper.detectPickerCurrentTab(
                picker.elements, picker.targetPackage, activeProjectFolderName
            );
            updateScreenDiagnostics(picker, callback);
        }

        boolean sawDistinctDuplicates = false;
        boolean sawVisualAmbiguity = false;
        int lastMatched = 0;
        int lastDeduped = 0;

        // === STRATEGY A: Exact deduplicated filename / accessibility metadata match on current grid ===
        emit(callback, currentTab.name(), "STRATEGY_A_EXACT_METADATA", 0, 0, "",
            "FINDING_SCENE_IMAGE_IN_PICKER", "Match exact filename or navigate Collections -> From this device", picker.targetPackage);
        SceneImageMatchResult matchA = UiCheckHelper.findExactSceneImageCandidates(picker.elements, expectedDisplayName);
        lastMatched = matchA.rawMatchCount;
        lastDeduped = matchA.deduplicatedCount;
        if (matchA.uniqueMatch != null) {
            recordTransition(picker, "EXACT_FILENAME_MATCH", callback);
            emit(callback, currentTab.name(), "STRATEGY_A_EXACT_METADATA", matchA.rawMatchCount, matchA.deduplicatedCount,
                "EXACT_FILENAME_A11Y", "IMAGE_IDENTIFIED", "Select verified scene thumbnail", picker.targetPackage);
            return buildSuccess(matchA.uniqueMatch, "EXACT_FILENAME_A11Y",
                "STRATEGY_A_EXACT_METADATA", currentTab.name(), matchA.rawMatchCount, matchA.deduplicatedCount,
                picker, "Unique filename match.");
        }
        if (matchA.hasDistinctDuplicates) {
            sawDistinctDuplicates = true;
            lastDuplicateCandidateCount = Math.max(lastDuplicateCandidateCount, matchA.deduplicatedCount);
            emitCollectionsDiag(callback);
            emit(callback, currentTab.name(), "STRATEGY_A_EXACT_METADATA", matchA.rawMatchCount, matchA.deduplicatedCount,
                "", "DUPLICATE_FILENAME_DETECTED", "Resolve canonical copy via Collections -> From this device or DocumentsUI", picker.targetPackage);
        }

        // === STRATEGY E (fast inline visual check on NON-EMPTY Photos grid when not ambiguous) ===
        if (!sawDistinctDuplicates
            && !UiCheckHelper.isPickerEmptySearchResults(picker.elements)
            && currentTab != PickerTab.COLLECTIONS_ROOT
            && currentTab != PickerTab.FROM_THIS_DEVICE
            && currentTab != PickerTab.DEVICE_FOLDERS
            && sourceImagePath != null && !sourceImagePath.isEmpty()) {
            List<UiElementInfo> gridTiles = UiCheckHelper.extractPickerThumbnailCandidates(picker.elements);
            if (!gridTiles.isEmpty()) {
                PickAttemptResult visA = tryVisualMatch(
                    picker, currentTab, "STRATEGY_E_VISUAL_PHOTOS_GRID", sceneNumber, expectedDisplayName,
                    sourceImagePath, sourceSha256, callback
                );
                if (visA != null && visA.found) {
                    recordTransition(picker, "VISUAL_MATCH_PHOTOS_GRID", callback);
                    return visA;
                }
                if (visA != null && visA.distinctDuplicates) {
                    sawVisualAmbiguity = true;
                    lastDuplicateCandidateCount = Math.max(lastDuplicateCandidateCount, Math.max(2, visA.dedupedCount));
                    lastFolderNavigationStatus = "MULTIPLE_IDENTICAL_THUMBNAILS_PREFER_PROJECT_FOLDER";
                    emitCollectionsDiag(callback);
                }
            }
        }

        // === STRATEGY B: Collections Root -> "From this device" -> Device Folders -> JARVIS_Flow/<Project_ID> ===
        PickAttemptResult colRes = runStrategyBCollections(
            picker, currentTab, sceneNumber, expectedDisplayName, activeProjectFolderName,
            sourceImagePath, sourceSha256, callback
        );
        if (colRes.found) {
            return colRes;
        }
        if (colRes.latestPickerScreen != null && colRes.latestPickerScreen.ok) {
            picker = colRes.latestPickerScreen;
        }
        sawDistinctDuplicates |= colRes.distinctDuplicates;
        lastMatched = Math.max(lastMatched, colRes.matchedCount);
        lastDeduped = Math.max(lastDeduped, colRes.dedupedCount);

        // No-progress watchdog check after Strategy B before pivoting to DocumentsUI.
        picker = watchdogPivotIfStuck(picker, "AFTER_COLLECTIONS_NO_PROGRESS", callback);

        // === STRATEGY C: Overflow three-dot menu -> Browse/Files -> DocumentsUI ===
        ActionOutcome freshForMenu = inspectPicker();
        if (freshForMenu.ok) picker = freshForMenu;
        updateScreenDiagnostics(picker, callback);
        UiElementInfo moreMenu = UiCheckHelper.findPickerMoreMenu(picker.elements);
        if (moreMenu != null) {
            emit(callback, UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage, activeProjectFolderName).name(),
                "STRATEGY_C_BROWSE_DOCUMENTS_UI", lastMatched, lastDeduped, "",
                "OPENING_PICKER_MENU", "Open Browse / Files to reach exact folder", picker.targetPackage);
            ActionOutcome menuClick = clickPickerElement(moreMenu, picker.elements);
            if (menuClick.ok) {
                ActionOutcome menuScreen = waitForPickerChange(picker);
                if (menuScreen.ok) {
                    if (!fingerprint(menuScreen).equals(fingerprint(picker))) {
                        recordTransition(menuScreen, "OPENED_OVERFLOW_MENU", callback);
                    }
                    picker = menuScreen;
                    updateScreenDiagnostics(picker, callback);
                    UiElementInfo browseOption = UiCheckHelper.findPickerBrowseOrFilesOption(picker.elements);
                    if (browseOption != null) {
                        emit(callback, UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage, activeProjectFolderName).name(),
                            "STRATEGY_C_BROWSE_DOCUMENTS_UI", lastMatched, lastDeduped, "",
                            "OPENING_DOCUMENTS_UI_BROWSE", "Navigate Pictures/JARVIS_Flow/<project>", picker.targetPackage);
                        ActionOutcome browseClick = clickPickerElement(browseOption, picker.elements);
                        if (browseClick.ok) {
                            ActionOutcome docScreen = waitForDocumentsUiOrChange(picker);
                            if (docScreen.ok) {
                                recordTransition(docScreen, "OPENED_DOCUMENTS_UI", callback);
                                picker = docScreen;
                                updateScreenDiagnostics(picker, callback);
                                PickAttemptResult docRes = runStrategyCDocumentsUi(
                                    picker, sceneNumber, expectedDisplayName, activeProjectFolderName,
                                    sourceImagePath, sourceSha256, callback
                                );
                                if (docRes.found) return docRes;
                                if (docRes.latestPickerScreen != null && docRes.latestPickerScreen.ok) {
                                    picker = docRes.latestPickerScreen;
                                }
                                sawDistinctDuplicates |= docRes.distinctDuplicates;
                                lastMatched = Math.max(lastMatched, docRes.matchedCount);
                                lastDeduped = Math.max(lastDeduped, docRes.dedupedCount);
                            }
                        }
                    } else {
                        driver.goBack("file_picker");
                        sleepQuietly(Math.min(pollIntervalMs, 200L));
                        ActionOutcome backScreen = inspectPicker();
                        if (backScreen.ok) picker = backScreen;
                        updateScreenDiagnostics(picker, callback);
                    }
                }
            }
        }

        // === STRATEGY D: Search Google Photos (verified exact/visual hit ONLY; closes keyboard & exits on empty!) ===
        ActionOutcome searchBase = inspectPicker();
        if (searchBase.ok) picker = searchBase;
        updateScreenDiagnostics(picker, callback);
        if (!JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE.equalsIgnoreCase(picker.targetPackage)) {
            UiElementInfo searchBar = UiCheckHelper.findPickerSearchBar(picker.elements);
            if (searchBar == null) {
                UiElementInfo photosTabForSearch = UiCheckHelper.findPickerPhotosTab(picker.elements);
                PickerTab tabBeforeSearch = UiCheckHelper.detectPickerCurrentTab(
                    picker.elements, picker.targetPackage, activeProjectFolderName
                );
                if (photosTabForSearch != null && tabBeforeSearch != PickerTab.PHOTOS) {
                    if (clickPickerElement(photosTabForSearch, picker.elements).ok) {
                        ActionOutcome returnedToPhotos = waitForPickerChange(picker);
                        if (returnedToPhotos.ok) picker = waitForPickerContent(returnedToPhotos);
                        recordTransition(picker, "RETURNED_PHOTOS_FOR_SEARCH", callback);
                        updateScreenDiagnostics(picker, callback);
                        searchBar = UiCheckHelper.findPickerSearchBar(picker.elements);
                    }
                }
            }
            if (searchBar != null) {
                PickAttemptResult searchRes = runStrategyDSearch(
                    picker, searchBar, sceneNumber, expectedDisplayName, sourceImagePath, sourceSha256, callback
                );
                if (searchRes.found) return searchRes;
                if (searchRes.latestPickerScreen != null && searchRes.latestPickerScreen.ok) {
                    picker = searchRes.latestPickerScreen;
                }
                sawDistinctDuplicates |= searchRes.distinctDuplicates;
            }
        }

        // === STRATEGY E (bounded scroll fallback on Photos tab AFTER Search/keyboard exited) ===
        if (!JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE.equalsIgnoreCase(picker.targetPackage)) {
            PickerTab tabNow = UiCheckHelper.detectPickerCurrentTab(
                picker.elements, picker.targetPackage, activeProjectFolderName
            );
            if (tabNow == PickerTab.SEARCH_EMPTY || tabNow == PickerTab.SEARCH || driver.isKeyboardVisible()) {
                picker = dismissKeyboardAndExitSearch(picker, callback);
                tabNow = UiCheckHelper.detectPickerCurrentTab(
                    picker.elements, picker.targetPackage, activeProjectFolderName
                );
            }
            UiElementInfo photosTab = UiCheckHelper.findPickerPhotosTab(picker.elements);
            if (photosTab != null && tabNow != PickerTab.PHOTOS) {
                if (clickPickerElement(photosTab, picker.elements).ok) {
                    ActionOutcome settled = waitForPickerChange(picker);
                    if (settled.ok) picker = waitForPickerContent(settled);
                    recordTransition(picker, "RETURNED_PHOTOS_FOR_SCROLL", callback);
                    updateScreenDiagnostics(picker, callback);
                }
            }
            if (!UiCheckHelper.isPickerEmptySearchResults(picker.elements)) {
                PickAttemptResult scrollRes = searchInsideCurrentGrid(
                    picker, "STRATEGY_E_VISUAL_SCROLL_GRID", PickerTab.PHOTOS,
                    sceneNumber, expectedDisplayName, sourceImagePath, sourceSha256, 3, callback
                );
                if (scrollRes.found) return scrollRes;
                sawDistinctDuplicates |= scrollRes.distinctDuplicates;
                lastMatched = Math.max(lastMatched, scrollRes.matchedCount);
                lastDeduped = Math.max(lastDeduped, scrollRes.dedupedCount);
                picker = scrollRes.latestPickerScreen != null ? scrollRes.latestPickerScreen : picker;
            }
        }

        updateScreenDiagnostics(picker, callback);
        PickerTab detectedFinalTab = UiCheckHelper.detectPickerCurrentTab(
            picker.elements, picker.targetPackage, activeProjectFolderName
        );
        if (detectedFinalTab == PickerTab.UNKNOWN && verifiedInsideProjectFolder) {
            detectedFinalTab = PickerTab.PROJECT_FOLDER;
        }
        String finalTab = detectedFinalTab.name();
        String reason;
        if (sawDistinctDuplicates || sawVisualAmbiguity) {
            reason = "Multiple identical/matching Scene " + sceneNumber
                + " candidates detected and could not be uniquely resolved via folder metadata.";
        } else {
            reason = "Exact scene image not found across Photos, Collections -> From this device, DocumentsUI, Search, or visual matching.";
        }
        return buildFail("ALL_STRATEGIES_EXHAUSTED", finalTab, lastMatched, lastDeduped,
            sawDistinctDuplicates || sawVisualAmbiguity, picker, reason);
    }

    /**
     * Explicit Android 16 Collections navigation:
     *   PHOTOS_GRID -> COLLECTIONS_ROOT -> FROM_THIS_DEVICE -> DEVICE_FOLDERS -> PROJECT_FOLDER
     * Verifies every single UI transition; never assumes opening Collections opened the project folder.
     */
    private PickAttemptResult runStrategyBCollections(
        ActionOutcome initialPicker,
        PickerTab initialTab,
        int sceneNumber,
        String expectedDisplayName,
        String projectFolderName,
        String sourceImagePath,
        String sourceSha256,
        StatusCallback callback
    ) {
        ActionOutcome picker = initialPicker;
        PickerTab currentTab = initialTab;
        boolean enteredCollectionsTab = (currentTab == PickerTab.COLLECTIONS_ROOT
            || currentTab == PickerTab.COLLECTIONS);

        // 1. Navigate to Collections tab if not already inside Collections / From this device / Device folders.
        if (currentTab != PickerTab.COLLECTIONS_ROOT
            && currentTab != PickerTab.COLLECTIONS
            && currentTab != PickerTab.FROM_THIS_DEVICE
            && currentTab != PickerTab.DEVICE_FOLDERS
            && currentTab != PickerTab.PROJECT_FOLDER) {
            UiElementInfo collectionsTab = UiCheckHelper.findPickerCollectionsTab(picker.elements);
            if (collectionsTab == null) {
                lastCollectionVisibility = "TAB_NOT_PRESENT";
                lastCollectionsRootDetected = "TAB_MISSING";
                emitExtended(callback);
                emitCollectionsDiag(callback);
                return buildFail("STRATEGY_B_COLLECTIONS_ALBUM", currentTab.name(), 0, 0, false, picker,
                    "Collections tab not visible.");
            }
            emit(callback, currentTab.name(), "STRATEGY_B_COLLECTIONS_ALBUM", 0, 0, "",
                "OPENING_COLLECTIONS_TAB", "Open Collections root and detect 'From this device'", picker.targetPackage);
            String beforeFp = fingerprint(picker);
            ActionOutcome tabClicked = clickPickerElement(collectionsTab, picker.elements);
            if (!tabClicked.ok) {
                lastCollectionVisibility = "TAB_CLICK_FAILED";
                lastCollectionsRootDetected = "CLICK_FAILED";
                emitCollectionsDiag(callback);
                return buildFail("STRATEGY_B_COLLECTIONS_ALBUM", currentTab.name(), 0, 0, false, picker,
                    "Could not click Collections tab.");
            }
            ActionOutcome colScreen = waitForPickerChange(picker);
            if (!colScreen.ok) {
                lastCollectionsRootDetected = "TRANSITION_FAILED";
                emitCollectionsDiag(callback);
                return buildFail("STRATEGY_B_COLLECTIONS_ALBUM", currentTab.name(), 0, 0, false, picker,
                    "Collections transition failed.");
            }
            picker = waitForPickerContent(colScreen);
            currentTab = UiCheckHelper.detectPickerCurrentTab(
                picker.elements, picker.targetPackage, projectFolderName
            );
            updateScreenDiagnostics(picker, callback);
            if (!fingerprint(picker).equals(beforeFp)) {
                enteredCollectionsTab = true;
                recordTransition(picker, "OPENED_COLLECTIONS_" + currentTab.name(), callback);
            } else {
                picker = watchdogPivotIfStuck(picker, "COLLECTIONS_TAB_NO_CHANGE", callback);
                currentTab = UiCheckHelper.detectPickerCurrentTab(
                    picker.elements, picker.targetPackage, projectFolderName
                );
            }
        }

        // Update visible album diagnostics immediately.
        lastVisibleAlbumNames = UiCheckHelper.extractVisibleAlbumNames(picker.elements);
        if (currentTab == PickerTab.COLLECTIONS_ROOT || UiCheckHelper.isCollectionsRootScreen(picker.elements)) {
            lastCollectionsRootDetected = "DETECTED";
        } else if (currentTab == PickerTab.FROM_THIS_DEVICE || currentTab == PickerTab.DEVICE_FOLDERS) {
            lastCollectionsRootDetected = "ALREADY_IN_DEVICE_FOLDERS";
        } else if (currentTab == PickerTab.COLLECTIONS) {
            lastCollectionsRootDetected = "FLAT_ALBUMS_VIEW";
        } else if (enteredCollectionsTab && !UiCheckHelper.extractUnlabeledCollectionCards(picker.elements).isEmpty()) {
            lastCollectionsRootDetected = "DETECTED_UNLABELED";
        } else {
            lastCollectionsRootDetected = "NOT_DETECTED_" + currentTab.name();
        }
        emitCollectionsDiag(callback);

        // 2. On Android 16 COLLECTIONS_ROOT (or unlabeled Collections cards after opening the Collections tab),
        //    open "From this device" (with scroll + clickable parent bounds + screenshot fallback).
        boolean hasUnlabeledCollections = enteredCollectionsTab
            && currentTab != PickerTab.FROM_THIS_DEVICE
            && currentTab != PickerTab.DEVICE_FOLDERS
            && currentTab != PickerTab.PROJECT_FOLDER
            && UiCheckHelper.findPickerAlbumFolder(picker.elements, projectFolderName) == null
            && !UiCheckHelper.extractUnlabeledCollectionCards(picker.elements).isEmpty();
        if (currentTab == PickerTab.COLLECTIONS_ROOT
            || UiCheckHelper.isCollectionsRootScreen(picker.elements)
            || hasUnlabeledCollections) {
            // If project folder happens to be directly pinned on Collections root, try it first!
            UiElementInfo directAlbum = UiCheckHelper.findPickerAlbumFolder(picker.elements, projectFolderName);
            if (directAlbum != null) {
                lastFromThisDeviceDetected = "SKIPPED_DIRECT_PROJECT_ALBUM";
                emitCollectionsDiag(callback);
                return openAndSearchProjectFolder(
                    picker, directAlbum, sceneNumber, expectedDisplayName, projectFolderName,
                    sourceImagePath, sourceSha256, callback
                );
            }

            ActionOutcome openedDevice = navigateFromThisDevice(picker, projectFolderName, callback);
            if (openedDevice != null && openedDevice.ok) {
                picker = waitForPickerContent(openedDevice);
                currentTab = UiCheckHelper.detectPickerCurrentTab(
                    picker.elements, picker.targetPackage, projectFolderName
                );
                lastVisibleAlbumNames = UiCheckHelper.extractVisibleAlbumNames(picker.elements);
                updateScreenDiagnostics(picker, callback);
                emitCollectionsDiag(callback);
            } else {
                // Do not assume Collections opened the project folder!
                lastFolderNavigationStatus = "FROM_THIS_DEVICE_NOT_OPENED";
                emitCollectionsDiag(callback);
                return buildFail("STRATEGY_B_COLLECTIONS_ROOT", currentTab.name(), 0, 0, false, picker,
                    "Collections root opened, but 'From this device' could not be entered.");
            }
        }

        // 3. Now inspect FROM_THIS_DEVICE / DEVICE_FOLDERS / COLLECTIONS for the JARVIS_Flow or project folder.
        if (currentTab == PickerTab.PROJECT_FOLDER) {
            lastCollectionVisibility = "VISIBLE";
            lastFolderNavigationStatus = "IN_PROJECT_FOLDER";
            emitExtended(callback);
            emitCollectionsDiag(callback);
            return searchInsideCurrentGrid(
                picker, "STRATEGY_B_PROJECT_FOLDER", PickerTab.PROJECT_FOLDER,
                sceneNumber, expectedDisplayName, sourceImagePath, sourceSha256, 2, callback
            );
        }

        lastFolderNavigationStatus = "SEARCHING_DEVICE_FOLDERS";
        emitCollectionsDiag(callback);
        UiElementInfo album = findAlbumWithScroll(picker, projectFolderName, MAX_DEVICE_FOLDER_SCROLLS, callback);
        if (album == null) {
            lastCollectionVisibility = "MISSING";
            lastFolderNavigationStatus = "PROJECT_FOLDER_NOT_FOUND";
            emitExtended(callback);
            emitCollectionsDiag(callback);
            return buildFail("STRATEGY_B_DEVICE_FOLDERS", currentTab.name(), 0, 0, false, picker,
                "JARVIS_Flow / " + projectFolderName + " folder not found inside device folders.");
        }

        return openAndSearchProjectFolder(
            picker, album, sceneNumber, expectedDisplayName, projectFolderName,
            sourceImagePath, sourceSha256, callback
        );
    }

    /**
     * Automatically locates and opens "From this device" from Android 16 Collections root:
     * 1) Fresh accessibility label search (+ bounded scroll up to MAX_COLLECTIONS_SCROLLS).
     * 2) Click verified clickable parent container (Compose rows wrap non-clickable TextViews).
     * 3) Retry with center-point tapAt if click() returned ok/fail without changing screen.
     * 4) If accessibility labels are absent, try authorized ephemeral screenshot-based candidate
     *    detection and verify the resulting screen after every tap (backing out of wrong categories).
     */
    private ActionOutcome navigateFromThisDevice(
        ActionOutcome initialCollections,
        String projectFolderName,
        StatusCallback callback
    ) {
        ActionOutcome current = initialCollections;
        String rootFp = fingerprint(current);

        // Pass 1: Fresh accessibility node + bounded scrolling
        UiElementInfo target = UiCheckHelper.findFromThisDeviceControl(current.elements);
        for (int scrollIdx = 0; target == null && scrollIdx < MAX_COLLECTIONS_SCROLLS; scrollIdx++) {
            if (Thread.currentThread().isInterrupted()) break;
            if (!UiCheckHelper.hasAnyScrollableContainer(current.elements)) break;
            emit(callback, PickerTab.COLLECTIONS_ROOT.name(), "STRATEGY_B_FROM_THIS_DEVICE", 0, 0, "",
                "SCROLLING_COLLECTIONS_FOR_FROM_THIS_DEVICE", "Locate 'From this device' category", current.targetPackage);
            String beforeScroll = fingerprint(current);
            driver.scroll("forward", "file_picker");
            sleepQuietly(Math.min(pollIntervalMs, 300L));
            ActionOutcome scrolled = inspectPicker();
            if (scrolled.ok && !scrolled.elements.isEmpty()) {
                current = scrolled;
                lastVisibleAlbumNames = UiCheckHelper.extractVisibleAlbumNames(current.elements);
                if (!fingerprint(current).equals(beforeScroll)) {
                    recordTransition(current, "SCROLLED_COLLECTIONS_" + (scrollIdx + 1), callback);
                } else {
                    break; // Bottom reached
                }
                target = UiCheckHelper.findFromThisDeviceControl(current.elements);
            } else {
                break;
            }
        }

        if (target != null) {
            UiElementInfo clickableParent = UiCheckHelper.resolveClickableParentBounds(current.elements, target);
            boolean usedParent = clickableParent != target;
            lastFromThisDeviceDetected = usedParent ? "FOUND_PARENT_BOUNDS" : "FOUND_A11Y";
            lastFolderNavigationStatus = "OPENING_FROM_THIS_DEVICE";
            emitCollectionsDiag(callback);
            emit(callback, PickerTab.COLLECTIONS_ROOT.name(), "STRATEGY_B_FROM_THIS_DEVICE", 0, 0, "",
                "OPENING_FROM_THIS_DEVICE", "Verify transition into device folders", current.targetPackage);

            String beforeClickFp = fingerprint(current);
            ActionOutcome clickRes = clickPickerElement(clickableParent, current.elements);
            ActionOutcome after = clickRes.ok ? waitForPickerChange(current) : null;
            if (after != null && after.ok && isVerifiedDeviceFoldersTransition(after, beforeClickFp, projectFolderName)) {
                recordTransition(after, "OPENED_FROM_THIS_DEVICE", callback);
                lastFolderNavigationStatus = "IN_FROM_THIS_DEVICE";
                emitCollectionsDiag(callback);
                return after;
            }

            // Second attempt: direct gesture tap at the center of verified clickable parent bounds!
            if (clickableParent.right > clickableParent.left && clickableParent.bottom > clickableParent.top) {
                float cx = (clickableParent.left + clickableParent.right) / 2f;
                float cy = (clickableParent.top + clickableParent.bottom) / 2f;
                lastWatchdogRecoveryStatus = "RETRY_PARENT_BOUNDS_TAP";
                emitCollectionsDiag(callback);
                ActionOutcome tapRes = driver.tapAt(cx, cy, "file_picker");
                if (tapRes.ok) {
                    ActionOutcome afterTap = waitForPickerChange(current);
                    if (afterTap.ok && isVerifiedDeviceFoldersTransition(afterTap, beforeClickFp, projectFolderName)) {
                        recordTransition(afterTap, "OPENED_FROM_THIS_DEVICE_TAP", callback);
                        lastFolderNavigationStatus = "IN_FROM_THIS_DEVICE";
                        emitCollectionsDiag(callback);
                        return afterTap;
                    }
                }
            }

            lastFromThisDeviceDetected = "FOUND_OPEN_FAILED";
            emitCollectionsDiag(callback);
            return null;
        }

        // Pass 2: Authorized ephemeral screenshot-based fallback when accessibility labels are unavailable.
        lastFromThisDeviceDetected = "A11Y_NOT_FOUND_TRYING_VISUAL";
        emitCollectionsDiag(callback);
        emit(callback, PickerTab.COLLECTIONS_ROOT.name(), "STRATEGY_B_VISUAL_FROM_THIS_DEVICE", 0, 0, "",
            "VISUAL_SCANNING_COLLECTIONS_CARDS", "Locate visible 'From this device' card and verify screen", current.targetPackage);
        ActionOutcome visualCandidates = driver.findFlowPickerFromThisDeviceVisual();
        if (visualCandidates != null && visualCandidates.ok && !visualCandidates.elements.isEmpty()) {
            int probes = Math.min(MAX_VISUAL_CARD_PROBES, visualCandidates.elements.size());
            for (int i = 0; i < probes; i++) {
                if (Thread.currentThread().isInterrupted()) break;
                UiElementInfo card = visualCandidates.elements.get(i);
                ActionOutcome tapped = clickPickerElement(card, current.elements);
                if (!tapped.ok) continue;
                ActionOutcome afterProbe = waitForPickerChange(current);
                if (!afterProbe.ok) continue;
                if (isVerifiedDeviceFoldersTransition(afterProbe, rootFp, projectFolderName)) {
                    lastFromThisDeviceDetected = "FOUND_VISUAL_VERIFIED";
                    lastFolderNavigationStatus = "IN_FROM_THIS_DEVICE";
                    recordTransition(afterProbe, "OPENED_FROM_THIS_DEVICE_VISUAL", callback);
                    emitCollectionsDiag(callback);
                    return afterProbe;
                }
                // Wrong category opened (e.g. People / Screenshots) -> go back cleanly to Collections root!
                if (!fingerprint(afterProbe).equals(rootFp)) {
                    driver.goBack("file_picker");
                    sleepQuietly(Math.min(pollIntervalMs, 250L));
                    ActionOutcome back = inspectPicker();
                    if (back.ok) current = back;
                }
            }
        }

        lastFromThisDeviceDetected = "NOT_FOUND";
        emitCollectionsDiag(callback);
        return null;
    }

    private boolean isVerifiedDeviceFoldersTransition(
        ActionOutcome screen,
        String beforeFingerprint,
        String projectFolderName
    ) {
        if (screen == null || !screen.ok) return false;
        String afterFp = fingerprint(screen);
        if (afterFp.equals(beforeFingerprint)) return false;
        if (UiCheckHelper.isCollectionsRootScreen(screen.elements)) return false;
        PickerTab tab = UiCheckHelper.detectPickerCurrentTab(screen.elements, screen.targetPackage, projectFolderName);
        if (tab == PickerTab.FROM_THIS_DEVICE
            || tab == PickerTab.DEVICE_FOLDERS
            || tab == PickerTab.PROJECT_FOLDER) {
            return true;
        }
        return UiCheckHelper.isFromThisDeviceOrDeviceFoldersScreen(screen.elements, screen.targetPackage)
            || UiCheckHelper.findPickerAlbumFolder(screen.elements, projectFolderName) != null;
    }

    /**
     * Opens a matched JARVIS_Flow or project-specific folder card, verifies transition into
     * PROJECT_FOLDER (entering a nested <projectFolder> subfolder if present), and searches strictly
     * inside that verified folder for the canonical scene image.
     */
    private PickAttemptResult openAndSearchProjectFolder(
        ActionOutcome beforeScreen,
        UiElementInfo albumCard,
        int sceneNumber,
        String expectedDisplayName,
        String projectFolderName,
        String sourceImagePath,
        String sourceSha256,
        StatusCallback callback
    ) {
        String beforeFp = fingerprint(beforeScreen);
        UiElementInfo clickable = UiCheckHelper.resolveClickableParentBounds(beforeScreen.elements, albumCard);
        lastCollectionVisibility = "VISIBLE";
        lastFolderNavigationStatus = "OPENING_PROJECT_FOLDER";
        emitExtended(callback);
        emitCollectionsDiag(callback);
        emit(callback, PickerTab.DEVICE_FOLDERS.name(), "STRATEGY_B_COLLECTIONS_ALBUM", 0, 0, "",
            "OPENING_JARVIS_FLOW_ALBUM", "Verify project folder opened and locate " + expectedDisplayName,
            beforeScreen.targetPackage);

        ActionOutcome clickRes = clickPickerElement(clickable, beforeScreen.elements);
        if (!clickRes.ok) {
            lastFolderNavigationStatus = "FOLDER_CLICK_FAILED";
            emitCollectionsDiag(callback);
            return buildFail("STRATEGY_B_PROJECT_FOLDER", PickerTab.DEVICE_FOLDERS.name(), 0, 0, false, beforeScreen,
                "Failed to click JARVIS_Flow folder.");
        }
        ActionOutcome inAlbum = waitForPickerChange(beforeScreen);
        if (!inAlbum.ok || fingerprint(inAlbum).equals(beforeFp)) {
            lastFolderNavigationStatus = "FOLDER_TRANSITION_UNVERIFIED";
            emitCollectionsDiag(callback);
            return buildFail("STRATEGY_B_PROJECT_FOLDER", PickerTab.DEVICE_FOLDERS.name(), 0, 0, false, beforeScreen,
                "Folder tap did not change the screen.");
        }
        ActionOutcome picker = waitForPickerContent(inAlbum);
        recordTransition(picker, "OPENED_FOLDER_" + (albumCard.text.isEmpty() ? albumCard.contentDesc : albumCard.text), callback);
        updateScreenDiagnostics(picker, callback);

        // If we opened generic JARVIS_Flow and it lists a nested clickable <projectFolder> subfolder, enter it!
        if (projectFolderName != null && !projectFolderName.isEmpty()) {
            UiElementInfo nestedProj = UiCheckHelper.findPickerAlbumFolder(picker.elements, projectFolderName);
            String projLower = projectFolderName.toLowerCase(Locale.ROOT);
            String nestedLabel = nestedProj == null ? "" : (
                (nestedProj.text == null ? "" : nestedProj.text) + " "
                + (nestedProj.contentDesc == null ? "" : nestedProj.contentDesc)
            ).toLowerCase(Locale.ROOT);
            boolean isNestedProjectSubfolder = nestedProj != null
                && nestedProj.clickable
                && nestedLabel.contains(projLower);
            if (isNestedProjectSubfolder) {
                String beforeNestedFp = fingerprint(picker);
                UiElementInfo nestedClick = UiCheckHelper.resolveClickableParentBounds(picker.elements, nestedProj);
                if (clickPickerElement(nestedClick, picker.elements).ok) {
                    ActionOutcome inNested = waitForPickerChange(picker);
                    if (inNested.ok && !fingerprint(inNested).equals(beforeNestedFp)) {
                        picker = waitForPickerContent(inNested);
                        recordTransition(picker, "OPENED_PROJECT_SUBFOLDER", callback);
                        updateScreenDiagnostics(picker, callback);
                    }
                }
            }
        }

        PickerTab finalFolderTab = UiCheckHelper.detectPickerCurrentTab(
            picker.elements, picker.targetPackage, projectFolderName
        );
        // Reject only clearly wrong root/search destinations; if we verified a folder click transition
        // into a non-root grid, Android 16 Photo Picker may omit the header label so preserve PROJECT_FOLDER.
        if (finalFolderTab == PickerTab.COLLECTIONS_ROOT
            || finalFolderTab == PickerTab.SEARCH_EMPTY
            || finalFolderTab == PickerTab.OVERFLOW_MENU) {
            verifiedInsideProjectFolder = false;
            lastFolderNavigationStatus = "FOLDER_TRANSITION_LANDED_" + finalFolderTab.name();
            emitCollectionsDiag(callback);
            return buildFail("STRATEGY_B_PROJECT_FOLDER", finalFolderTab.name(), 0, 0, false, picker,
                "Folder tap landed on " + finalFolderTab.name() + " instead of project folder.");
        }
        if (finalFolderTab != PickerTab.PROJECT_FOLDER) {
            finalFolderTab = PickerTab.PROJECT_FOLDER;
        }
        verifiedInsideProjectFolder = true;
        lastFolderIdentity = formatFolderIdentity(projectFolderName);
        lastActualPickerScreen = driver.isKeyboardVisible() ? "PROJECT_FOLDER_KEYBOARD_OPEN" : "PROJECT_FOLDER";
        lastFolderNavigationStatus = "IN_PROJECT_FOLDER";
        lastVisibleAlbumNames = UiCheckHelper.extractVisibleAlbumNames(picker.elements);
        emitExtended(callback);
        emitCollectionsDiag(callback);
        emitIdentityDiag(callback);

        return searchInsideCurrentGrid(
            picker, "STRATEGY_B_PROJECT_FOLDER", finalFolderTab,
            sceneNumber, expectedDisplayName, sourceImagePath, sourceSha256, 2, callback
        );
    }

    private PickAttemptResult searchInsideCurrentGrid(
        ActionOutcome initialPicker,
        String strategyLabel,
        PickerTab tab,
        int sceneNumber,
        String expectedDisplayName,
        String sourceImagePath,
        String sourceSha256,
        int maxScrolls,
        StatusCallback callback
    ) {
        ActionOutcome picker = initialPicker;
        boolean sawDup = false;
        int matchedCount = 0;
        int dedupedCount = 0;
        for (int attempt = 0; attempt <= maxScrolls; attempt++) {
            if (Thread.currentThread().isInterrupted()) break;
            if (UiCheckHelper.isPickerEmptySearchResults(picker.elements)) {
                break; // Never run visual matching on an empty search screen!
            }
            SceneImageMatchResult metaMatch = UiCheckHelper.findExactSceneImageCandidates(picker.elements, expectedDisplayName);
            matchedCount = metaMatch.rawMatchCount;
            dedupedCount = metaMatch.deduplicatedCount;
            if (metaMatch.uniqueMatch != null) {
                recordTransition(picker, "EXACT_IMAGE_FOUND_IN_" + tab.name(), callback);
                emit(callback, tab.name(), strategyLabel, matchedCount, dedupedCount, "EXACT_FILENAME_A11Y",
                    "IMAGE_IDENTIFIED", "Select verified scene thumbnail", picker.targetPackage);
                return buildSuccess(metaMatch.uniqueMatch, "EXACT_FILENAME_A11Y",
                    strategyLabel, tab.name(), matchedCount, dedupedCount, picker, "Matched by exact filename.");
            }
            if (metaMatch.hasDistinctDuplicates) {
                sawDup = true;
                lastDuplicateCandidateCount = Math.max(lastDuplicateCandidateCount, metaMatch.deduplicatedCount);
                emitCollectionsDiag(callback);
            }
            if (!metaMatch.hasDistinctDuplicates) {
                List<UiElementInfo> gridTiles = UiCheckHelper.extractPickerThumbnailCandidates(picker.elements);
                boolean inVerifiedProjectFolder = tab == PickerTab.PROJECT_FOLDER
                    && verifiedInsideProjectFolder
                    && "IN_PROJECT_FOLDER".equals(lastFolderNavigationStatus);
                if (!gridTiles.isEmpty()) {
                    lastThumbnailBounds = UiCheckHelper.formatElementBounds(gridTiles.get(0));
                    emitIdentityDiag(callback);
                }
                PickAttemptResult vis = null;
                boolean canTryVisual = sourceImagePath != null && !sourceImagePath.isEmpty()
                    && (!gridTiles.isEmpty() || inVerifiedProjectFolder);
                if (canTryVisual) {
                    vis = tryVisualMatch(
                        picker, tab, strategyLabel, sceneNumber, expectedDisplayName,
                        sourceImagePath, sourceSha256, callback
                    );
                    if (vis != null && vis.found) {
                        recordTransition(picker, "VISUAL_MATCH_FOUND_IN_" + tab.name(), callback);
                        return vis;
                    }
                    if (vis != null) {
                        sawDup |= vis.distinctDuplicates;
                        if (vis.distinctDuplicates) {
                            lastDuplicateCandidateCount = Math.max(lastDuplicateCandidateCount, Math.max(2, vis.dedupedCount));
                            emitCollectionsDiag(callback);
                        }
                        dedupedCount = Math.max(dedupedCount, vis.dedupedCount);
                    }
                }
                // Safe verified single-thumbnail fallback: STRICTLY inside a verified project folder
                // when EXACTLY ONE visible thumbnail exists AND independent MediaStore inventory
                // confirms the folder contains exactly 1 canonical image matching this scene.
                boolean visContradicts = vis != null && (vis.distinctDuplicates
                    || (vis.detail != null && (vis.detail.contains("AMBIGUOUS") || vis.detail.contains("WRONG_IMAGE"))));
                if (inVerifiedProjectFolder
                    && !visContradicts
                    && gridTiles.size() == 1
                    && activeFolderInventory != null
                    && activeFolderInventory.verified
                    && activeFolderInventory.totalImageCount == 1
                    && activeFolderInventory.matchingCanonicalCount == 1
                    && isInventoryMatchingScene(activeFolderInventory, sceneNumber, expectedDisplayName)) {
                    UiElementInfo singleTile = gridTiles.get(0);
                    lastThumbnailBounds = UiCheckHelper.formatElementBounds(singleTile);
                    lastSelectionEvidence = "FOLDER=" + lastFolderIdentity
                        + ";INVENTORY=" + activeFolderInventory.toSummaryString()
                        + ";BOUNDS=" + lastThumbnailBounds
                        + ";VISIBLE_TILES=1"
                        + (lastVisualMatchScore.isEmpty() ? "" : ";VISUAL=" + lastVisualMatchScore);
                    recordTransition(picker, "VERIFIED_SINGLE_THUMBNAIL_IN_PROJECT_FOLDER", callback);
                    emitIdentityDiag(callback);
                    emit(callback, tab.name(), strategyLabel, 1, 1,
                        "VERIFIED_SINGLE_THUMBNAIL_PROJECT_FOLDER_INVENTORY", "IMAGE_IDENTIFIED",
                        "Select sole verified canonical thumbnail in project folder", picker.targetPackage);
                    return buildSuccess(singleTile, "VERIFIED_SINGLE_THUMBNAIL_PROJECT_FOLDER_INVENTORY",
                        strategyLabel, tab.name(), 1, 1, picker, lastSelectionEvidence);
                }
            }
            // Some Android 16 album tiles have only a date description. A unique live MediaStore
            // inventory + exact project header + singleton real photo is independent identity proof.
            // Never use this on Photos, Search, generic JARVIS_Flow or an ambiguous grid.
            if (!sawDup && tab == PickerTab.PROJECT_FOLDER && inventoryVerifier != null
                && !driver.isKeyboardVisible()
                && UiCheckHelper.findSingletonProjectPhoto(picker.elements, activeProjectFolderName) != null) {
                boolean inventoryOk = inventoryVerifier.isVerifiedSingleton(expectedDisplayName, activeProjectFolderName);
                if (inventoryOk) {
                    ActionOutcome fresh = inspectPicker();
                    UiElementInfo onlyPhoto = fresh.ok && picker.targetPackage.equals(fresh.targetPackage)
                        && fingerprint(picker).equals(fingerprint(fresh)) && !driver.isKeyboardVisible()
                        ? UiCheckHelper.findSingletonProjectPhoto(fresh.elements, activeProjectFolderName) : null;
                    if (onlyPhoto != null) {
                        lastFolderNavigationStatus = "VERIFIED_SINGLETON_PROJECT_INVENTORY";
                        lastActualPickerScreen = PickerTab.PROJECT_FOLDER.name();
                        recordTransition(fresh, "VERIFIED_SINGLETON_PROJECT_PHOTO", callback);
                        emit(callback, tab.name(), strategyLabel, 1, 1, "VERIFIED_SINGLETON_PROJECT_FOLDER",
                            "IMAGE_IDENTIFIED", "Exact album + live MediaStore SHA-256 + single photo; tap verified bounds "
                                + UiCheckHelper.formatElementBounds(onlyPhoto), fresh.targetPackage);
                        return buildSuccess(onlyPhoto, "VERIFIED_SINGLETON_PROJECT_FOLDER",
                            strategyLabel, tab.name(), 1, 1, fresh,
                            "Exact album title and independently verified singleton MediaStore image.");
                    }
                }
                lastFolderNavigationStatus = inventoryOk ? "SINGLETON_UI_CHANGED" : "SINGLETON_INVENTORY_UNPROVEN";
                emitCollectionsDiag(callback);
            }
            if (attempt < maxScrolls && UiCheckHelper.hasAnyScrollableContainer(picker.elements)) {
                emit(callback, tab.name(), strategyLabel, matchedCount, dedupedCount, "",
                    "SCROLLING_PICKER_GRID_" + (attempt + 1), "Scan next thumbnails", picker.targetPackage);
                String beforeScrollFp = fingerprint(picker);
                driver.scroll("forward", "file_picker");
                sleepQuietly(Math.min(pollIntervalMs, 350L));
                ActionOutcome scrolled = inspectPicker();
                if (scrolled.ok && !scrolled.elements.isEmpty()) {
                    picker = scrolled;
                    if (!fingerprint(picker).equals(beforeScrollFp)) {
                        recordTransition(picker, "SCROLLED_GRID_" + (attempt + 1), callback);
                    } else {
                        break; // Reached bottom; stop scrolling!
                    }
                    updateScreenDiagnostics(picker, callback);
                }
            } else {
                break;
            }
        }
        return buildFail(strategyLabel, tab.name(), matchedCount, dedupedCount, sawDup, picker, "Not found in current grid.");
    }

    private PickAttemptResult runStrategyCDocumentsUi(
        ActionOutcome initialDoc,
        int sceneNumber,
        String expectedDisplayName,
        String projectFolderName,
        String sourceImagePath,
        String sourceSha256,
        StatusCallback callback
    ) {
        ActionOutcome doc = initialDoc;
        String[] folderPath = new String[]{"Pictures", GoogleFlowImageHandoff.ROOT_FOLDER_NAME, projectFolderName};

        UiElementInfo directFile = findDocumentsFileWithScroll(doc, expectedDisplayName);
        if (directFile != null) {
            recordTransition(doc, "DOCUMENTS_UI_EXACT_MATCH", callback);
            emit(callback, PickerTab.DOCUMENTS_UI.name(), "STRATEGY_C_BROWSE_DOCUMENTS_UI", 1, 1,
                "DOCUMENTS_UI_EXACT_PATH", "IMAGE_IDENTIFIED", "Select exact file in DocumentsUI", doc.targetPackage);
            return buildSuccess(directFile, "DOCUMENTS_UI_EXACT_PATH",
                "STRATEGY_C_BROWSE_DOCUMENTS_UI", PickerTab.DOCUMENTS_UI.name(), 1, 1, doc,
                "Found exact file in DocumentsUI.");
        }

        if (UiCheckHelper.findDocumentsUiEntry(doc.elements, "Pictures") == null
            && UiCheckHelper.findDocumentsUiEntry(doc.elements, GoogleFlowImageHandoff.ROOT_FOLDER_NAME) == null) {
            UiElementInfo rootsBtn = UiCheckHelper.findDocumentsUiRootAction(
                doc.elements, "Internal storage", "Device storage", "Phone"
            );
            if (rootsBtn != null && clickPickerElement(rootsBtn, doc.elements).ok) {
                ActionOutcome afterRoots = waitForPickerChange(doc);
                if (afterRoots.ok) {
                    doc = afterRoots;
                    UiElementInfo storage = UiCheckHelper.findDocumentsUiRootAction(
                        doc.elements, "Internal storage", "Device storage", "Phone"
                    );
                    if (storage != null && clickPickerElement(storage, doc.elements).ok) {
                        ActionOutcome inStorage = waitForPickerChange(doc);
                        if (inStorage.ok) doc = inStorage;
                    }
                }
            }
        }

        for (String folder : folderPath) {
            if (folder == null || folder.trim().isEmpty()) continue;
            UiElementInfo maybeFile = UiCheckHelper.findDocumentsUiEntry(doc.elements, expectedDisplayName);
            if (maybeFile != null) {
                recordTransition(doc, "DOCUMENTS_UI_EXACT_MATCH", callback);
                emit(callback, PickerTab.DOCUMENTS_UI.name(), "STRATEGY_C_BROWSE_DOCUMENTS_UI", 1, 1,
                    "DOCUMENTS_UI_EXACT_PATH", "IMAGE_IDENTIFIED", "Select exact file in DocumentsUI", doc.targetPackage);
                return buildSuccess(maybeFile, "DOCUMENTS_UI_EXACT_PATH",
                    "STRATEGY_C_BROWSE_DOCUMENTS_UI", PickerTab.DOCUMENTS_UI.name(), 1, 1, doc,
                    "Found exact file in DocumentsUI.");
            }
            UiElementInfo entry = findDocumentsFolderWithScroll(doc, folder);
            if (entry != null) {
                emit(callback, PickerTab.DOCUMENTS_UI.name(), "STRATEGY_C_BROWSE_DOCUMENTS_UI", 0, 0, "",
                    "OPENING_FOLDER_" + folder, "Navigate to " + expectedDisplayName, doc.targetPackage);
                if (clickPickerElement(entry, doc.elements).ok) {
                    ActionOutcome next = waitForPickerChange(doc);
                    if (next.ok) {
                        doc = next;
                        recordTransition(doc, "DOCUMENTS_UI_OPENED_" + folder, callback);
                    }
                }
            }
        }

        UiElementInfo exactFile = findDocumentsFileWithScroll(doc, expectedDisplayName);
        if (exactFile != null) {
            recordTransition(doc, "DOCUMENTS_UI_EXACT_MATCH", callback);
            emit(callback, PickerTab.DOCUMENTS_UI.name(), "STRATEGY_C_BROWSE_DOCUMENTS_UI", 1, 1,
                "DOCUMENTS_UI_EXACT_PATH", "IMAGE_IDENTIFIED", "Select exact file in DocumentsUI", doc.targetPackage);
            return buildSuccess(exactFile, "DOCUMENTS_UI_EXACT_PATH",
                "STRATEGY_C_BROWSE_DOCUMENTS_UI", PickerTab.DOCUMENTS_UI.name(), 1, 1, doc,
                "Found exact file in DocumentsUI.");
        }

        if (sourceImagePath != null && !sourceImagePath.isEmpty()
            && !UiCheckHelper.extractPickerThumbnailCandidates(doc.elements).isEmpty()) {
            PickAttemptResult vis = tryVisualMatch(
                doc, PickerTab.DOCUMENTS_UI, "STRATEGY_C_DOCUMENTS_VISUAL", sceneNumber, expectedDisplayName,
                sourceImagePath, sourceSha256, callback
            );
            if (vis != null && vis.found) return vis;
        }

        boolean dup = UiCheckHelper.hasDuplicateSceneImageMatch(doc.elements, expectedDisplayName);
        return buildFail("STRATEGY_C_BROWSE_DOCUMENTS_UI", PickerTab.DOCUMENTS_UI.name(),
            0, 0, dup, doc, "Exact file not found via DocumentsUI.");
    }

    private PickAttemptResult runStrategyDSearch(
        ActionOutcome initialPicker,
        UiElementInfo searchBar,
        int sceneNumber,
        String expectedDisplayName,
        String sourceImagePath,
        String sourceSha256,
        StatusCallback callback
    ) {
        ActionOutcome picker = initialPicker;
        String queryStem = expectedDisplayName;
        int dot = queryStem.lastIndexOf('.');
        if (dot > 0) queryStem = queryStem.substring(0, dot);

        lastSearchSubmissionStatus = "OPENING_SEARCH";
        emitExtended(callback);
        emit(callback, PickerTab.SEARCH.name(), "STRATEGY_D_SEARCH_QUERY", 0, 0, "",
            "SEARCHING_PICKER_" + queryStem, "Verify exact search match (never pick first result)", picker.targetPackage);

        UiElementInfo input = searchBar.editable ? searchBar : null;
        if (input == null) {
            if (!clickPickerElement(searchBar, picker.elements).ok) {
                lastSearchSubmissionStatus = "OPEN_FAILED";
                emitExtended(callback);
                return buildFail("STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH.name(),
                    0, 0, false, picker, "Could not open Search.");
            }
            ActionOutcome opened = waitForPickerChange(picker);
            if (opened.ok) {
                picker = opened;
                input = UiCheckHelper.findPickerSearchBar(picker.elements);
                if (input != null && !input.editable) {
                    input = findAnyEditableSearchField(picker.elements);
                }
            }
        }
        if (input == null || !input.editable) {
            lastSearchSubmissionStatus = "INPUT_NOT_EDITABLE";
            emitExtended(callback);
            return buildFail("STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH.name(),
                0, 0, false, picker, "Search input field not editable.");
        }

        ActionOutcome typed = driver.setText(
            input.viewId, input.contentDesc, UiCheckHelper.resolveInputSelectorText(input),
            queryStem, "file_picker"
        );
        if (!typed.ok) {
            lastSearchSubmissionStatus = "ENTRY_FAILED";
            emitExtended(callback);
            return buildFail("STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH.name(),
                0, 0, false, picker, "Search query entry failed.");
        }

        ActionOutcome submitted = driver.submitSearchAction("file_picker");
        lastSearchSubmissionStatus = (submitted != null && submitted.ok) ? "SUBMITTED_IME_ENTER" : "TYPED_AUTO_FILTER";
        emitExtended(callback);

        ActionOutcome results = waitForPickerChange(picker);
        if (results.ok) {
            picker = waitForSearchResultsToSettle(results);
        }
        updateScreenDiagnostics(picker, callback);

        if (UiCheckHelper.isPickerEmptySearchResults(picker.elements)) {
            lastSearchSubmissionStatus = "EMPTY_RESULTS_EXITED";
            emitExtended(callback);
            emit(callback, PickerTab.SEARCH_EMPTY.name(), "STRATEGY_D_SEARCH_QUERY", 0, 0, "",
                "EXITING_EMPTY_SEARCH", "Close keyboard and exit empty Google Photos Search", picker.targetPackage);
            ActionOutcome exited = dismissKeyboardAndExitSearch(picker, callback);
            return buildFail("STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH_EMPTY.name(),
                0, 0, false, exited, "Google Photos Search returned empty results; exited cleanly to picker root.");
        }

        SceneImageMatchResult meta = UiCheckHelper.findExactSceneImageCandidates(picker.elements, expectedDisplayName);
        if (meta.uniqueMatch != null) {
            lastSearchSubmissionStatus = "EXACT_HIT";
            emitExtended(callback);
            recordTransition(picker, "SEARCH_EXACT_HIT", callback);
            emit(callback, PickerTab.SEARCH.name(), "STRATEGY_D_SEARCH_QUERY", meta.rawMatchCount, meta.deduplicatedCount,
                "SEARCH_EXACT_FILENAME", "IMAGE_IDENTIFIED", "Select verified search result", picker.targetPackage);
            return buildSuccess(meta.uniqueMatch, "SEARCH_EXACT_FILENAME",
                "STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH.name(), meta.rawMatchCount, meta.deduplicatedCount,
                picker, "Verified exact filename in Search.");
        }
        if (!meta.hasDistinctDuplicates
            && sourceImagePath != null && !sourceImagePath.isEmpty()
            && !UiCheckHelper.extractPickerThumbnailCandidates(picker.elements).isEmpty()) {
            PickAttemptResult vis = tryVisualMatch(
                picker, PickerTab.SEARCH, "STRATEGY_D_SEARCH_VISUAL", sceneNumber, expectedDisplayName,
                sourceImagePath, sourceSha256, callback
            );
            if (vis != null && vis.found) {
                lastSearchSubmissionStatus = "VISUAL_HIT";
                emitExtended(callback);
                recordTransition(picker, "SEARCH_VISUAL_HIT", callback);
                return vis;
            }
        }

        lastSearchSubmissionStatus = "NO_VERIFIED_MATCH_EXITED";
        emitExtended(callback);
        ActionOutcome exited = dismissKeyboardAndExitSearch(picker, callback);
        return buildFail("STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH.name(),
            meta.rawMatchCount, meta.deduplicatedCount, meta.hasDistinctDuplicates,
            exited, "Search did not return a uniquely verified match; exited cleanly to picker root.");
    }

    /** No-progress watchdog: detects stagnant screens and safely pivots or refreshes picker state. */
    private ActionOutcome watchdogPivotIfStuck(ActionOutcome current, String reasonTag, StatusCallback callback) {
        long now = System.currentTimeMillis();
        String fp = fingerprint(current);
        lastIdleTimeMs = Math.max(0L, now - lastSuccessfulTransitionAtMs);
        boolean unchanged = !lastWatchdogFingerprint.isEmpty() && lastWatchdogFingerprint.equals(fp);
        boolean stale = lastIdleTimeMs >= Math.min(transitionTimeoutMs, 2500L);
        if (!unchanged && !stale) {
            return current;
        }
        watchdogRecoveryCount++;
        lastWatchdogRecoveryStatus = "PIVOTING_" + reasonTag + "_#" + watchdogRecoveryCount;
        emitCollectionsDiag(callback);

        if (driver.isKeyboardVisible()) {
            driver.dismissPickerKeyboard();
            sleepQuietly(Math.min(pollIntervalMs, 200L));
        }
        ActionOutcome fresh = inspectPicker();
        if (fresh.ok) {
            if (!fingerprint(fresh).equals(fp)) {
                recordTransition(fresh, "WATCHDOG_REFRESHED", callback);
            }
            return fresh;
        }
        return current;
    }

    private void recordTransition(ActionOutcome screen, String label, StatusCallback callback) {
        long now = System.currentTimeMillis();
        lastWatchdogFingerprint = fingerprint(screen);
        lastSuccessfulTransitionAtMs = now;
        lastIdleTimeMs = 0L;
        lastSuccessfulUiTransition = label;
        emitCollectionsDiag(callback);
    }

    /** Safely dismisses an open soft keyboard and exits Search/overflow menu back to the Photo Picker root. */
    private ActionOutcome dismissKeyboardAndExitSearch(ActionOutcome initial, StatusCallback callback) {
        ActionOutcome current = initial;
        if (driver.isKeyboardVisible()) {
            ActionOutcome kbDismiss = driver.dismissPickerKeyboard();
            if (kbDismiss != null && kbDismiss.ok) {
                lastKeyboardState = "DISMISSED";
            } else {
                driver.goBack("file_picker");
                lastKeyboardState = "BACK_DISMISSED";
            }
            sleepQuietly(Math.min(pollIntervalMs, 250L));
            ActionOutcome afterKb = inspectPicker();
            if (afterKb.ok) current = afterKb;
            updateScreenDiagnostics(current, callback);
        } else {
            lastKeyboardState = "CLOSED";
        }

        for (int i = 0; i < 2; i++) {
            PickerTab tab = UiCheckHelper.detectPickerCurrentTab(
                current.elements, current.targetPackage, activeProjectFolderName
            );
            if (tab == PickerTab.PHOTOS
                || tab == PickerTab.COLLECTIONS
                || tab == PickerTab.COLLECTIONS_ROOT
                || tab == PickerTab.FROM_THIS_DEVICE
                || tab == PickerTab.DEVICE_FOLDERS
                || tab == PickerTab.PROJECT_FOLDER
                || tab == PickerTab.DOCUMENTS_UI) {
                break;
            }
            UiElementInfo closeOrBack = UiCheckHelper.findPickerSearchCloseOrBackAction(current.elements);
            if (closeOrBack != null) {
                clickPickerElement(closeOrBack, current.elements);
            } else {
                if (tab == PickerTab.SEARCH_EMPTY || tab == PickerTab.SEARCH
                    || tab == PickerTab.OVERFLOW_MENU || tab == PickerTab.SEARCH_LOADING) {
                    driver.goBack("file_picker");
                } else {
                    break;
                }
            }
            sleepQuietly(Math.min(pollIntervalMs, 250L));
            ActionOutcome refreshed = inspectPicker();
            if (refreshed.ok) {
                current = refreshed;
                recordTransition(current, "EXITED_OVERLAY", callback);
                updateScreenDiagnostics(current, callback);
            }
        }
        return current;
    }

    private ActionOutcome waitForSearchResultsToSettle(ActionOutcome initial) {
        ActionOutcome current = initial;
        long deadline = System.currentTimeMillis() + Math.min(transitionTimeoutMs, 2500L);
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            PickerTab tab = UiCheckHelper.detectPickerCurrentTab(
                current.elements, current.targetPackage, activeProjectFolderName
            );
            if (tab != PickerTab.SEARCH_LOADING && tab != PickerTab.LOADING) {
                return current;
            }
            sleepQuietly(Math.min(pollIntervalMs, 250L));
            ActionOutcome next = inspectPicker();
            if (next.ok) current = next;
        }
        return current;
    }

    private PickAttemptResult tryVisualMatch(
        ActionOutcome picker,
        PickerTab tab,
        String strategyLabel,
        int sceneNumber,
        String expectedDisplayName,
        String sourceImagePath,
        String sourceSha256,
        StatusCallback callback
    ) {
        List<UiElementInfo> gridTiles = UiCheckHelper.extractPickerThumbnailCandidates(picker.elements);
        int candidateCount = gridTiles.size();
        boolean allowScreenshotTileFallback = (tab == PickerTab.PROJECT_FOLDER && verifiedInsideProjectFolder);
        if (candidateCount == 0 && !allowScreenshotTileFallback) {
            return buildFail(strategyLabel, tab.name(), 0, 0, false, picker, "No thumbnail candidates on screen.");
        }
        if (candidateCount == 1) {
            lastThumbnailBounds = UiCheckHelper.formatElementBounds(gridTiles.get(0));
        }
        emit(callback, tab.name(), strategyLabel, 0, candidateCount, "",
            "VISUAL_MATCHING_PICKER_GRID", "Compare thumbnails against verified scene image", picker.targetPackage);
        ActionOutcome visual = driver.findFlowPickerVisualThumbnail(
            sourceImagePath, sourceSha256, activeFallbackJpegRef, sceneNumber, expectedDisplayName
        );
        if (visual != null && visual.detail != null) {
            String score = extractDiagValue(visual.detail, "score");
            if (score.isEmpty()) score = extractDiagValue(visual.detail, "best");
            if (!score.isEmpty()) lastVisualMatchScore = score;
            String bounds = extractDiagValue(visual.detail, "bounds");
            if (!bounds.isEmpty()) lastThumbnailBounds = bounds;
            emitIdentityDiag(callback);
        }
        if (visual != null && visual.ok && !visual.elements.isEmpty()) {
            UiElementInfo hit = visual.elements.get(0);
            if (lastThumbnailBounds.isEmpty()) {
                lastThumbnailBounds = UiCheckHelper.formatElementBounds(hit);
            }
            lastSelectionEvidence = "METHOD=VISUAL_PERCEPTUAL_HASH"
                + (lastFolderIdentity.isEmpty() ? "" : ";FOLDER=" + lastFolderIdentity)
                + ";BOUNDS=" + lastThumbnailBounds
                + (lastVisualMatchScore.isEmpty() ? "" : ";SCORE=" + lastVisualMatchScore);
            emitIdentityDiag(callback);
            emit(callback, tab.name(), strategyLabel, 1, Math.max(1, candidateCount),
                "VISUAL_PERCEPTUAL_HASH", "IMAGE_IDENTIFIED", "Select visually verified scene thumbnail",
                picker.targetPackage);
            return buildSuccess(hit, "VISUAL_PERCEPTUAL_HASH",
                strategyLabel, tab.name(), 1, Math.max(1, candidateCount), picker, visual.detail);
        }
        boolean ambiguous = visual != null && visual.detail != null && visual.detail.contains("AMBIGUOUS");
        return buildFail(strategyLabel, tab.name(), 0, candidateCount, ambiguous, picker,
            visual != null ? visual.detail : "Visual match unavailable.");
    }

    private UiElementInfo findAlbumWithScroll(
        ActionOutcome picker,
        String projectFolderName,
        int maxScrolls,
        StatusCallback callback
    ) {
        UiElementInfo found = UiCheckHelper.findPickerAlbumFolder(picker.elements, projectFolderName);
        if (found != null) return found;
        for (int i = 0; i < maxScrolls; i++) {
            if (Thread.currentThread().isInterrupted()) break;
            if (!UiCheckHelper.hasAnyScrollableContainer(picker.elements)) break;
            String beforeFp = fingerprint(picker);
            emit(callback, PickerTab.DEVICE_FOLDERS.name(), "STRATEGY_B_DEVICE_FOLDERS", 0, 0, "",
                "SCROLLING_DEVICE_FOLDERS_" + (i + 1), "Locate JARVIS_Flow / " + projectFolderName, picker.targetPackage);
            driver.scroll("forward", "file_picker");
            sleepQuietly(Math.min(pollIntervalMs, 300L));
            ActionOutcome next = inspectPicker();
            if (next.ok && !next.elements.isEmpty()) {
                picker = next;
                lastVisibleAlbumNames = UiCheckHelper.extractVisibleAlbumNames(picker.elements);
                if (!fingerprint(picker).equals(beforeFp)) {
                    recordTransition(picker, "SCROLLED_DEVICE_FOLDERS_" + (i + 1), callback);
                } else {
                    break; // Bottom reached
                }
                found = UiCheckHelper.findPickerAlbumFolder(picker.elements, projectFolderName);
                if (found != null) return found;
            }
        }
        return null;
    }

    private UiElementInfo findDocumentsFolderWithScroll(ActionOutcome doc, String folderName) {
        UiElementInfo found = UiCheckHelper.findDocumentsUiEntry(doc.elements, folderName);
        if (found != null) return found;
        for (int i = 0; i < 2; i++) {
            if (!UiCheckHelper.hasAnyScrollableContainer(doc.elements)) break;
            driver.scroll("forward", "file_picker");
            sleepQuietly(Math.min(pollIntervalMs, 300L));
            ActionOutcome next = inspectPicker();
            if (next.ok && !next.elements.isEmpty()) {
                doc = next;
                found = UiCheckHelper.findDocumentsUiEntry(doc.elements, folderName);
                if (found != null) return found;
            }
        }
        return null;
    }

    private UiElementInfo findDocumentsFileWithScroll(ActionOutcome doc, String displayName) {
        UiElementInfo found = UiCheckHelper.findDocumentsUiEntry(doc.elements, displayName);
        if (found != null) return found;
        for (int i = 0; i < 2; i++) {
            if (!UiCheckHelper.hasAnyScrollableContainer(doc.elements)) break;
            driver.scroll("forward", "file_picker");
            sleepQuietly(Math.min(pollIntervalMs, 300L));
            ActionOutcome next = inspectPicker();
            if (next.ok && !next.elements.isEmpty()) {
                doc = next;
                found = UiCheckHelper.findDocumentsUiEntry(doc.elements, displayName);
                if (found != null) return found;
            }
        }
        return null;
    }

    private ActionOutcome waitForPickerContent(ActionOutcome initial) {
        ActionOutcome current = initial;
        long deadline = System.currentTimeMillis() + Math.min(transitionTimeoutMs, 2500L);
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            boolean hasTiles = !UiCheckHelper.extractPickerThumbnailCandidates(current.elements).isEmpty();
            boolean isLoading = UiCheckHelper.isPickerLoadingScreen(current.elements);
            boolean hasEntries = !current.elements.isEmpty() && current.elements.size() >= 3;
            if (hasTiles || (hasEntries && !isLoading && !UiCheckHelper.isProjectLoadingScreen(current.elements))) {
                return current;
            }
            sleepQuietly(Math.min(pollIntervalMs, 250L));
            ActionOutcome next = inspectPicker();
            if (next.ok) current = next;
        }
        return current;
    }

    private ActionOutcome waitForPickerChange(ActionOutcome before) {
        long seqBefore = driver.getUiTransitionSequence();
        String fpBefore = fingerprint(before);
        long deadline = System.currentTimeMillis() + Math.min(transitionTimeoutMs, 3000L);
        ActionOutcome last = before;
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            sleepQuietly(Math.min(pollIntervalMs, 250L));
            ActionOutcome next = inspectPicker();
            if (next.ok) {
                last = next;
                if (driver.getUiTransitionSequence() != seqBefore || !fpBefore.equals(fingerprint(next))) {
                    return next;
                }
            }
        }
        return last;
    }

    private ActionOutcome waitForDocumentsUiOrChange(ActionOutcome before) {
        long seqBefore = driver.getUiTransitionSequence();
        String fpBefore = fingerprint(before);
        long deadline = System.currentTimeMillis() + Math.min(transitionTimeoutMs, 4000L);
        ActionOutcome last = before;
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            sleepQuietly(Math.min(pollIntervalMs, 250L));
            ActionOutcome next = inspectPicker();
            if (next.ok) {
                last = next;
                if (JarvisAccessibilityService.PKG_DOCUMENTS_UI_GOOGLE.equalsIgnoreCase(next.targetPackage)) {
                    return next;
                }
                if (driver.getUiTransitionSequence() != seqBefore || !fpBefore.equals(fingerprint(next))) {
                    return next;
                }
            }
        }
        return last;
    }

    private ActionOutcome inspectPicker() {
        return driver.inspectScreen("file_picker");
    }

    ActionOutcome clickPickerElement(UiElementInfo el) {
        return clickPickerElement(el, null);
    }

    ActionOutcome clickPickerElement(UiElementInfo el, List<UiElementInfo> screenElements) {
        if (el == null) {
            lastClickResult = "FAILED_NULL_ELEMENT";
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "Null picker element.", "file_picker");
        }
        UiElementInfo resolved = (screenElements != null)
            ? UiCheckHelper.resolveClickableParentBounds(screenElements, el)
            : el;
        boolean hasSelector = !el.viewId.isEmpty() || !el.contentDesc.isEmpty() || !el.text.isEmpty();
        if (hasSelector) {
            ActionOutcome clicked = driver.click(el.viewId, el.contentDesc, el.text, "file_picker");
            if (clicked.ok) {
                lastClickResult = "A11Y_CLICK_OK";
                return clicked;
            }
        }
        if (resolved != el && (!resolved.viewId.isEmpty() || !resolved.contentDesc.isEmpty() || !resolved.text.isEmpty())) {
            ActionOutcome clickedParent = driver.click(resolved.viewId, resolved.contentDesc, resolved.text, "file_picker");
            if (clickedParent.ok) {
                lastClickResult = "PARENT_A11Y_CLICK_OK";
                return clickedParent;
            }
        }
        UiElementInfo tapTarget = (resolved.right > resolved.left && resolved.bottom > resolved.top) ? resolved : el;
        if (tapTarget.right > tapTarget.left && tapTarget.bottom > tapTarget.top) {
            float cx = (tapTarget.left + tapTarget.right) / 2f;
            float cy = (tapTarget.top + tapTarget.bottom) / 2f;
            ActionOutcome tapped = driver.tapAt(cx, cy, "file_picker");
            lastClickResult = tapped.ok
                ? String.format(Locale.US, "COORDINATE_TAP_OK (%.0f,%.0f)", cx, cy)
                : ("COORDINATE_TAP_FAILED_" + tapped.code);
            return tapped;
        }
        lastClickResult = "FAILED_NO_BOUNDS_OR_SELECTOR";
        return ActionOutcome.error("ELEMENT_NOT_FOUND", "Picker node not clickable.", "file_picker");
    }

    private void updateScreenDiagnostics(ActionOutcome picker, StatusCallback callback) {
        if (picker == null) return;
        boolean kb = driver.isKeyboardVisible();
        if (kb) {
            lastKeyboardState = "OPEN";
        } else if ("OPEN".equals(lastKeyboardState)) {
            lastKeyboardState = "CLOSED";
        }
        String described = UiCheckHelper.describePickerScreen(
            picker.elements, picker.targetPackage, activeProjectFolderName, kb
        );
        if (verifiedInsideProjectFolder && (described.equals("UNKNOWN") || described.equals("UNKNOWN_KEYBOARD_OPEN"))) {
            described = kb ? "PROJECT_FOLDER_KEYBOARD_OPEN" : "PROJECT_FOLDER";
        }
        lastActualPickerScreen = described;
        lastIdleTimeMs = Math.max(0L, System.currentTimeMillis() - lastSuccessfulTransitionAtMs);
        emitExtended(callback);
        emitCollectionsDiag(callback);
        emitIdentityDiag(callback);
    }

    private void emitExtended(StatusCallback callback) {
        if (callback != null) {
            callback.onExtendedDiagnostics(
                lastActualPickerScreen, lastSearchSubmissionStatus, lastKeyboardState, lastCollectionVisibility
            );
        }
    }

    private void emitCollectionsDiag(StatusCallback callback) {
        if (callback != null) {
            callback.onCollectionsDiagnostics(
                lastCollectionsRootDetected,
                lastFromThisDeviceDetected,
                lastFolderNavigationStatus,
                lastVisibleAlbumNames,
                lastDuplicateCandidateCount,
                lastSuccessfulUiTransition,
                lastIdleTimeMs,
                lastWatchdogRecoveryStatus
            );
        }
    }

    private void emitIdentityDiag(StatusCallback callback) {
        if (callback != null) {
            callback.onPickerIdentityDiagnostics(
                lastFolderIdentity,
                lastExpectedMediaStoreInventory,
                lastThumbnailBounds,
                lastVisualMatchScore,
                lastSelectionEvidence,
                lastClickResult
            );
        }
    }

    private static String formatFolderIdentity(String projectFolderName) {
        if (projectFolderName == null || projectFolderName.trim().isEmpty()) {
            return GoogleFlowImageHandoff.ROOT_FOLDER_NAME;
        }
        return GoogleFlowImageHandoff.ROOT_FOLDER_NAME + "/" + projectFolderName.trim();
    }

    private static boolean isInventoryMatchingScene(
        GoogleFlowImageHandoff.FolderInventoryResult inv,
        int sceneNumber,
        String expectedDisplayName
    ) {
        if (inv == null || !inv.verified || inv.matchedDisplayName.isEmpty()) return false;
        String lowerFile = inv.matchedDisplayName.toLowerCase(Locale.ROOT);
        String expectedStem = GoogleFlowImageHandoff.buildSceneStem(sceneNumber).toLowerCase(Locale.ROOT);
        if (lowerFile.startsWith(expectedStem + ".")) return true;
        return expectedDisplayName != null && !expectedDisplayName.trim().isEmpty()
            && lowerFile.equals(expectedDisplayName.trim().toLowerCase(Locale.ROOT));
    }

    private static String extractDiagValue(String detail, String key) {
        if (detail == null || key == null || key.isEmpty()) return "";
        String token = key + "=";
        int idx = detail.indexOf(token);
        if (idx < 0) return "";
        int start = idx + token.length();
        int end = start;
        while (end < detail.length()) {
            char c = detail.charAt(end);
            if (c == ' ' || c == ')' || c == ';') break;
            if (c == ',' && (end + 1 >= detail.length() || detail.charAt(end + 1) == ' '
                || Character.isLetter(detail.charAt(end + 1)))) break;
            end++;
        }
        return detail.substring(start, end).trim();
    }

    private PickAttemptResult buildSuccess(
        UiElementInfo element, String matchMethod, String strategyUsed, String pickerTab,
        int matchedCount, int dedupedCount, ActionOutcome picker, String detail
    ) {
        return new PickAttemptResult(true, element, matchMethod, strategyUsed, pickerTab,
            matchedCount, dedupedCount, false, picker, detail,
            lastActualPickerScreen, lastSearchSubmissionStatus, lastKeyboardState, lastCollectionVisibility,
            lastCollectionsRootDetected, lastFromThisDeviceDetected, lastFolderNavigationStatus,
            lastVisibleAlbumNames, lastDuplicateCandidateCount, lastSuccessfulUiTransition,
            lastIdleTimeMs, lastWatchdogRecoveryStatus,
            lastFolderIdentity, lastExpectedMediaStoreInventory, lastThumbnailBounds,
            lastVisualMatchScore, lastSelectionEvidence, lastClickResult);
    }

    private PickAttemptResult buildFail(
        String strategyUsed, String pickerTab, int matchedCount, int dedupedCount,
        boolean distinctDuplicates, ActionOutcome picker, String detail
    ) {
        return new PickAttemptResult(false, null, "", strategyUsed, pickerTab,
            matchedCount, dedupedCount, distinctDuplicates, picker, detail,
            lastActualPickerScreen, lastSearchSubmissionStatus, lastKeyboardState, lastCollectionVisibility,
            lastCollectionsRootDetected, lastFromThisDeviceDetected, lastFolderNavigationStatus,
            lastVisibleAlbumNames, lastDuplicateCandidateCount, lastSuccessfulUiTransition,
            lastIdleTimeMs, lastWatchdogRecoveryStatus,
            lastFolderIdentity, lastExpectedMediaStoreInventory, lastThumbnailBounds,
            lastVisualMatchScore, lastSelectionEvidence, lastClickResult);
    }

    private static UiElementInfo findAnyEditableSearchField(List<UiElementInfo> elements) {
        if (elements == null) return null;
        for (UiElementInfo el : elements) {
            if (el != null && el.enabled && el.editable) {
                return el;
            }
        }
        return null;
    }

    private static String fingerprint(ActionOutcome outcome) {
        StringBuilder sb = new StringBuilder();
        if (outcome == null) return "";
        sb.append(outcome.targetPackage).append('|').append(outcome.elements.size()).append('|');
        int limit = Math.min(outcome.elements.size(), 25);
        for (int i = 0; i < limit; i++) {
            UiElementInfo el = outcome.elements.get(i);
            if (el == null) continue;
            if (!el.text.isEmpty()) sb.append(el.text.toLowerCase(Locale.ROOT)).append(';');
            else if (!el.contentDesc.isEmpty()) sb.append(el.contentDesc.toLowerCase(Locale.ROOT)).append(';');
            else if (!el.viewId.isEmpty()) sb.append(el.viewId).append(';');
        }
        return sb.toString();
    }

    private static void emit(
        StatusCallback callback,
        String tab,
        String strategy,
        int matched,
        int deduped,
        String method,
        String action,
        String nextAutoAction,
        String pkg
    ) {
        if (callback != null) {
            callback.onUpdate(tab, strategy, matched, deduped, method, action, nextAutoAction, pkg);
        }
    }

    private static void sleepQuietly(long ms) {
        if (ms <= 0L) return;
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}

