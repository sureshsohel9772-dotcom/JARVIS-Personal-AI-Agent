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
 * Strategy order (never picks the first, newest, or random gallery image):
 * 0. Recover stale picker state: if opened on OVERFLOW_MENU, SEARCH_EMPTY, or open soft keyboard,
 *    dismiss keyboard and exit Search back to the picker root cleanly.
 * - Strategy A: Exact deduplicated filename / accessibility metadata match on current grid.
 * - Strategy E (fast inline check): Authorized ephemeral visual thumbnail comparison on current
 *   NON-EMPTY grid when filenames are hidden (common on Android 16 Photo Picker 3-column grid).
 * - Strategy B: Collections tab -> JARVIS_Flow / project-specific album -> exact or visual match.
 * - Strategy C: Overflow menu -> Browse/Files -> DocumentsUI -> Pictures/JARVIS_Flow/<Project_ID>/<filename>.
 * - Strategy D: Search Google Photos (submits query via IME Enter when supported; NEVER runs visual
 *   matching on an empty search screen; closes keyboard and exits Search back to picker root on empty/miss).
 * - Bounded forward scroll + fresh inspection on the Photos root grid.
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
                distinctDuplicates, latestPickerScreen, detail, "", "", "", "");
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
            String collectionVisibility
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
        }
    }

    private final AutomationDriver driver;
    private final long pollIntervalMs;
    private final long transitionTimeoutMs;

    private String lastActualPickerScreen = "UNKNOWN";
    private String lastSearchSubmissionStatus = "";
    private String lastKeyboardState = "UNKNOWN";
    private String lastCollectionVisibility = "UNKNOWN";

    FlowPhotoPickerNavigator(
        AutomationDriver driver,
        long pollIntervalMs,
        long transitionTimeoutMs
    ) {
        this.driver = driver;
        this.pollIntervalMs = Math.max(10L, pollIntervalMs);
        this.transitionTimeoutMs = Math.max(200L, transitionTimeoutMs);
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
        lastActualPickerScreen = "UNKNOWN";
        lastSearchSubmissionStatus = "";
        lastKeyboardState = driver.isKeyboardVisible() ? "OPEN" : "CLOSED";
        lastCollectionVisibility = "UNKNOWN";

        ActionOutcome picker = initialPicker;
        if (picker == null || !picker.ok) {
            return buildFail("INIT", "UNKNOWN", 0, 0, false, picker, "Picker unavailable.");
        }

        // Wait briefly for initial grid population (Android 16 Photo Picker often renders chrome before thumbnails).
        picker = waitForPickerContent(picker);
        PickerTab currentTab = UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage);
        updateScreenDiagnostics(picker, callback);

        // If already in DocumentsUI, go straight to Strategy C exact folder/file navigation.
        if (currentTab == PickerTab.DOCUMENTS_UI) {
            return runStrategyCDocumentsUi(
                picker, sceneNumber, expectedDisplayName, projectFolderName, sourceImagePath, sourceSha256, callback
            );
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
            currentTab = UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage);
            updateScreenDiagnostics(picker, callback);
        }

        boolean sawDistinctDuplicates = false;
        int lastMatched = 0;
        int lastDeduped = 0;

        // === STRATEGY A: Exact filename / accessibility metadata match (deduplicated) ===
        emit(callback, currentTab.name(), "STRATEGY_A_EXACT_METADATA", 0, 0, "",
            "FINDING_SCENE_IMAGE_IN_PICKER", "Match exact filename or visual thumbnail", picker.targetPackage);
        SceneImageMatchResult matchA = UiCheckHelper.findExactSceneImageCandidates(picker.elements, expectedDisplayName);
        lastMatched = matchA.rawMatchCount;
        lastDeduped = matchA.deduplicatedCount;
        if (matchA.uniqueMatch != null) {
            emit(callback, currentTab.name(), "STRATEGY_A_EXACT_METADATA", matchA.rawMatchCount, matchA.deduplicatedCount,
                "EXACT_FILENAME_A11Y", "IMAGE_IDENTIFIED", "Select verified scene thumbnail", picker.targetPackage);
            return buildSuccess(matchA.uniqueMatch, "EXACT_FILENAME_A11Y",
                "STRATEGY_A_EXACT_METADATA", currentTab.name(), matchA.rawMatchCount, matchA.deduplicatedCount,
                picker, "Unique filename match.");
        }
        if (matchA.hasDistinctDuplicates) {
            sawDistinctDuplicates = true;
            emit(callback, currentTab.name(), "STRATEGY_A_EXACT_METADATA", matchA.rawMatchCount, matchA.deduplicatedCount,
                "", "DUPLICATE_FILENAME_DETECTED", "Resolve canonical copy via Collections or DocumentsUI", picker.targetPackage);
        }

        // === STRATEGY E (quick pass on visible NON-EMPTY Photos grid when filenames are hidden) ===
        if (!sawDistinctDuplicates
            && !UiCheckHelper.isPickerEmptySearchResults(picker.elements)
            && sourceImagePath != null && !sourceImagePath.isEmpty()) {
            List<UiElementInfo> gridTiles = UiCheckHelper.extractPickerThumbnailCandidates(picker.elements);
            if (!gridTiles.isEmpty()) {
                PickAttemptResult visA = tryVisualMatch(
                    picker, currentTab, "STRATEGY_E_VISUAL_PHOTOS_GRID", sceneNumber, expectedDisplayName,
                    sourceImagePath, sourceSha256, callback
                );
                if (visA != null && visA.found) {
                    return visA;
                }
            }
        }

        // === STRATEGY B: Collections tab -> JARVIS_Flow / project album -> exact or visual match ===
        UiElementInfo collectionsTab = UiCheckHelper.findPickerCollectionsTab(picker.elements);
        if (collectionsTab != null) {
            emit(callback, currentTab.name(), "STRATEGY_B_COLLECTIONS_ALBUM", lastMatched, lastDeduped, "",
                "OPENING_COLLECTIONS_TAB", "Open JARVIS_Flow album in Collections", picker.targetPackage);
            ActionOutcome tabClicked = clickPickerElement(collectionsTab);
            if (tabClicked.ok) {
                ActionOutcome colScreen = waitForPickerChange(picker);
                if (colScreen.ok) {
                    picker = waitForPickerContent(colScreen);
                    currentTab = UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage);
                    updateScreenDiagnostics(picker, callback);
                    UiElementInfo album = findAlbumWithScroll(picker, projectFolderName);
                    if (album != null) {
                        lastCollectionVisibility = "VISIBLE";
                        emitExtended(callback);
                        emit(callback, PickerTab.COLLECTIONS.name(), "STRATEGY_B_COLLECTIONS_ALBUM", 0, 0, "",
                            "OPENING_JARVIS_FLOW_ALBUM", "Locate exact scene image in JARVIS_Flow", picker.targetPackage);
                        ActionOutcome albumClick = clickPickerElement(album);
                        if (albumClick.ok) {
                            ActionOutcome inAlbum = waitForPickerChange(picker);
                            if (inAlbum.ok) {
                                picker = waitForPickerContent(inAlbum);
                                updateScreenDiagnostics(picker, callback);
                                PickAttemptResult albumRes = searchInsideCurrentGrid(
                                    picker, "STRATEGY_B_COLLECTIONS_ALBUM", PickerTab.COLLECTIONS,
                                    sceneNumber, expectedDisplayName, sourceImagePath, sourceSha256, 2, callback
                                );
                                if (albumRes.found) return albumRes;
                                sawDistinctDuplicates |= albumRes.distinctDuplicates;
                                lastMatched = albumRes.matchedCount;
                                lastDeduped = albumRes.dedupedCount;
                            }
                        }
                    } else {
                        lastCollectionVisibility = "MISSING";
                        emitExtended(callback);
                    }
                }
            }
        } else {
            lastCollectionVisibility = "TAB_NOT_PRESENT";
            emitExtended(callback);
        }

        // === STRATEGY C: Overflow three-dot menu -> Browse/Files -> DocumentsUI ===
        ActionOutcome freshForMenu = inspectPicker();
        if (freshForMenu.ok) picker = freshForMenu;
        updateScreenDiagnostics(picker, callback);
        UiElementInfo moreMenu = UiCheckHelper.findPickerMoreMenu(picker.elements);
        if (moreMenu != null) {
            emit(callback, UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage).name(),
                "STRATEGY_C_BROWSE_DOCUMENTS_UI", lastMatched, lastDeduped, "",
                "OPENING_PICKER_MENU", "Open Browse / Files to reach exact folder", picker.targetPackage);
            ActionOutcome menuClick = clickPickerElement(moreMenu);
            if (menuClick.ok) {
                ActionOutcome menuScreen = waitForPickerChange(picker);
                if (menuScreen.ok) {
                    picker = menuScreen;
                    updateScreenDiagnostics(picker, callback);
                    UiElementInfo browseOption = UiCheckHelper.findPickerBrowseOrFilesOption(picker.elements);
                    if (browseOption != null) {
                        emit(callback, UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage).name(),
                            "STRATEGY_C_BROWSE_DOCUMENTS_UI", lastMatched, lastDeduped, "",
                            "OPENING_DOCUMENTS_UI_BROWSE", "Navigate Pictures/JARVIS_Flow/<project>", picker.targetPackage);
                        ActionOutcome browseClick = clickPickerElement(browseOption);
                        if (browseClick.ok) {
                            ActionOutcome docScreen = waitForDocumentsUiOrChange(picker);
                            if (docScreen.ok) {
                                picker = docScreen;
                                updateScreenDiagnostics(picker, callback);
                                PickAttemptResult docRes = runStrategyCDocumentsUi(
                                    picker, sceneNumber, expectedDisplayName, projectFolderName,
                                    sourceImagePath, sourceSha256, callback
                                );
                                if (docRes.found) return docRes;
                                if (docRes.latestPickerScreen != null && docRes.latestPickerScreen.ok) {
                                    picker = docRes.latestPickerScreen;
                                }
                                sawDistinctDuplicates |= docRes.distinctDuplicates;
                                lastMatched = docRes.matchedCount;
                                lastDeduped = docRes.dedupedCount;
                            }
                        }
                    } else {
                        // Close overflow menu cleanly so Strategy D / E can interact with main picker UI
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
                PickerTab tabBeforeSearch = UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage);
                if (photosTabForSearch != null && tabBeforeSearch != PickerTab.PHOTOS) {
                    if (clickPickerElement(photosTabForSearch).ok) {
                        ActionOutcome returnedToPhotos = waitForPickerChange(picker);
                        if (returnedToPhotos.ok) picker = waitForPickerContent(returnedToPhotos);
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
            PickerTab tabNow = UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage);
            if (tabNow == PickerTab.SEARCH_EMPTY || tabNow == PickerTab.SEARCH || driver.isKeyboardVisible()) {
                picker = dismissKeyboardAndExitSearch(picker, callback);
                tabNow = UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage);
            }
            UiElementInfo photosTab = UiCheckHelper.findPickerPhotosTab(picker.elements);
            if (photosTab != null && tabNow != PickerTab.PHOTOS) {
                if (clickPickerElement(photosTab).ok) {
                    ActionOutcome settled = waitForPickerChange(picker);
                    if (settled.ok) picker = waitForPickerContent(settled);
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
        String finalTab = UiCheckHelper.detectPickerCurrentTab(picker.elements, picker.targetPackage).name();
        String reason = sawDistinctDuplicates
            ? "Multiple distinct matching files detected and not uniquely resolvable."
            : "Exact scene image not found across Photos, Collections, DocumentsUI, Search, or visual matching.";
        return buildFail("ALL_STRATEGIES_EXHAUSTED", finalTab, lastMatched, lastDeduped,
            sawDistinctDuplicates, picker, reason);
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
                emit(callback, tab.name(), strategyLabel, matchedCount, dedupedCount, "EXACT_FILENAME_A11Y",
                    "IMAGE_IDENTIFIED", "Select verified scene thumbnail", picker.targetPackage);
                return buildSuccess(metaMatch.uniqueMatch, "EXACT_FILENAME_A11Y",
                    strategyLabel, tab.name(), matchedCount, dedupedCount, picker, "Matched by exact filename.");
            }
            if (metaMatch.hasDistinctDuplicates) {
                sawDup = true;
            }
            if (!metaMatch.hasDistinctDuplicates && sourceImagePath != null && !sourceImagePath.isEmpty()) {
                List<UiElementInfo> gridTiles = UiCheckHelper.extractPickerThumbnailCandidates(picker.elements);
                if (!gridTiles.isEmpty()) {
                    PickAttemptResult vis = tryVisualMatch(
                        picker, tab, strategyLabel, sceneNumber, expectedDisplayName,
                        sourceImagePath, sourceSha256, callback
                    );
                    if (vis != null && vis.found) {
                        return vis;
                    }
                    if (vis != null) {
                        dedupedCount = Math.max(dedupedCount, vis.dedupedCount);
                    }
                }
            }
            if (attempt < maxScrolls && UiCheckHelper.hasAnyScrollableContainer(picker.elements)) {
                emit(callback, tab.name(), strategyLabel, matchedCount, dedupedCount, "",
                    "SCROLLING_PICKER_GRID_" + (attempt + 1), "Scan next thumbnails", picker.targetPackage);
                driver.scroll("forward", "file_picker");
                sleepQuietly(Math.min(pollIntervalMs, 350L));
                ActionOutcome scrolled = inspectPicker();
                if (scrolled.ok && !scrolled.elements.isEmpty()) {
                    picker = scrolled;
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
            if (rootsBtn != null && clickPickerElement(rootsBtn).ok) {
                ActionOutcome afterRoots = waitForPickerChange(doc);
                if (afterRoots.ok) {
                    doc = afterRoots;
                    UiElementInfo storage = UiCheckHelper.findDocumentsUiRootAction(
                        doc.elements, "Internal storage", "Device storage", "Phone"
                    );
                    if (storage != null && clickPickerElement(storage).ok) {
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
                if (clickPickerElement(entry).ok) {
                    ActionOutcome next = waitForPickerChange(doc);
                    if (next.ok) doc = next;
                }
            }
        }

        UiElementInfo exactFile = findDocumentsFileWithScroll(doc, expectedDisplayName);
        if (exactFile != null) {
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
            if (!clickPickerElement(searchBar).ok) {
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

        // Explicitly submit IME Search/Enter if supported by the active search input.
        ActionOutcome submitted = driver.submitSearchAction("file_picker");
        lastSearchSubmissionStatus = (submitted != null && submitted.ok) ? "SUBMITTED_IME_ENTER" : "TYPED_AUTO_FILTER";
        emitExtended(callback);

        ActionOutcome results = waitForPickerChange(picker);
        if (results.ok) {
            picker = waitForSearchResultsToSettle(results);
        }
        updateScreenDiagnostics(picker, callback);

        // CRITICAL FIX: Detect empty Google Photos Search FIRST!
        // Never attempt visual grid matching on an empty search screen with keyboard open.
        if (UiCheckHelper.isPickerEmptySearchResults(picker.elements)) {
            lastSearchSubmissionStatus = "EMPTY_RESULTS_EXITED";
            emitExtended(callback);
            emit(callback, PickerTab.SEARCH_EMPTY.name(), "STRATEGY_D_SEARCH_QUERY", 0, 0, "",
                "EXITING_EMPTY_SEARCH", "Close keyboard and exit empty Google Photos Search", picker.targetPackage);
            ActionOutcome exited = dismissKeyboardAndExitSearch(picker, callback);
            return buildFail("STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH_EMPTY.name(),
                0, 0, false, exited, "Google Photos Search returned empty results; exited cleanly to picker root.");
        }

        // Strict verification: ONLY accept exact filename match or verified visual match. NEVER first result!
        SceneImageMatchResult meta = UiCheckHelper.findExactSceneImageCandidates(picker.elements, expectedDisplayName);
        if (meta.uniqueMatch != null) {
            lastSearchSubmissionStatus = "EXACT_HIT";
            emitExtended(callback);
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
                return vis;
            }
        }

        // No verified hit in Search: cleanly close keyboard & exit Search before returning to picker root.
        lastSearchSubmissionStatus = "NO_VERIFIED_MATCH_EXITED";
        emitExtended(callback);
        ActionOutcome exited = dismissKeyboardAndExitSearch(picker, callback);
        return buildFail("STRATEGY_D_SEARCH_QUERY", PickerTab.SEARCH.name(),
            meta.rawMatchCount, meta.deduplicatedCount, meta.hasDistinctDuplicates,
            exited, "Search did not return a uniquely verified match; exited cleanly to picker root.");
    }

    /** Safely dismisses an open soft keyboard and exits Search/overflow menu back to the Photo Picker root. */
    private ActionOutcome dismissKeyboardAndExitSearch(ActionOutcome initial, StatusCallback callback) {
        ActionOutcome current = initial;
        // 1. Dismiss keyboard first ONLY when a soft keyboard window is genuinely visible (never exits picker).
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

        // 2. Exit Search / overflow menu back to Photos or Collections root (bounded to 2 taps/backs).
        for (int i = 0; i < 2; i++) {
            PickerTab tab = UiCheckHelper.detectPickerCurrentTab(current.elements, current.targetPackage);
            if (tab == PickerTab.PHOTOS || tab == PickerTab.COLLECTIONS || tab == PickerTab.DOCUMENTS_UI) {
                break;
            }
            UiElementInfo closeOrBack = UiCheckHelper.findPickerSearchCloseOrBackAction(current.elements);
            if (closeOrBack != null) {
                clickPickerElement(closeOrBack);
            } else {
                // Only call goBack if still inside picker search/overflow so we don't accidentally close the picker.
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
                updateScreenDiagnostics(current, callback);
            }
        }
        return current;
    }

    private ActionOutcome waitForSearchResultsToSettle(ActionOutcome initial) {
        ActionOutcome current = initial;
        long deadline = System.currentTimeMillis() + Math.min(transitionTimeoutMs, 2500L);
        while (System.currentTimeMillis() < deadline && !Thread.currentThread().isInterrupted()) {
            PickerTab tab = UiCheckHelper.detectPickerCurrentTab(current.elements, current.targetPackage);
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
        if (candidateCount == 0) {
            return buildFail(strategyLabel, tab.name(), 0, 0, false, picker, "No thumbnail candidates on screen.");
        }
        emit(callback, tab.name(), strategyLabel, 0, candidateCount, "",
            "VISUAL_MATCHING_PICKER_GRID", "Compare thumbnails against verified scene image", picker.targetPackage);
        ActionOutcome visual = driver.findFlowPickerVisualThumbnail(
            sourceImagePath, sourceSha256, sceneNumber, expectedDisplayName
        );
        if (visual != null && visual.ok && !visual.elements.isEmpty()) {
            UiElementInfo hit = visual.elements.get(0);
            emit(callback, tab.name(), strategyLabel, 1, Math.max(1, candidateCount),
                "VISUAL_PERCEPTUAL_HASH", "IMAGE_IDENTIFIED", "Select visually verified scene thumbnail",
                picker.targetPackage);
            return buildSuccess(hit, "VISUAL_PERCEPTUAL_HASH",
                strategyLabel, tab.name(), 1, Math.max(1, candidateCount), picker, visual.detail);
        }
        return buildFail(strategyLabel, tab.name(), 0, candidateCount,
            visual != null && visual.detail.contains("AMBIGUOUS"), picker,
            visual != null ? visual.detail : "Visual match unavailable.");
    }

    private UiElementInfo findAlbumWithScroll(ActionOutcome picker, String projectFolderName) {
        UiElementInfo found = UiCheckHelper.findPickerAlbumFolder(picker.elements, projectFolderName);
        if (found != null) return found;
        for (int i = 0; i < 2; i++) {
            if (!UiCheckHelper.hasAnyScrollableContainer(picker.elements)) break;
            driver.scroll("forward", "file_picker");
            sleepQuietly(Math.min(pollIntervalMs, 300L));
            ActionOutcome next = inspectPicker();
            if (next.ok && !next.elements.isEmpty()) {
                picker = next;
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
            boolean hasEntries = !current.elements.isEmpty() && current.elements.size() >= 4;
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
        if (el == null) {
            return ActionOutcome.error("ELEMENT_NOT_FOUND", "Null picker element.", "file_picker");
        }
        boolean hasSelector = !el.viewId.isEmpty() || !el.contentDesc.isEmpty() || !el.text.isEmpty();
        if (hasSelector) {
            ActionOutcome clicked = driver.click(el.viewId, el.contentDesc, el.text, "file_picker");
            if (clicked.ok) return clicked;
        }
        if (el.right > el.left && el.bottom > el.top) {
            return driver.tapAt((el.left + el.right) / 2f, (el.top + el.bottom) / 2f, "file_picker");
        }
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
        lastActualPickerScreen = UiCheckHelper.describePickerScreen(picker.elements, picker.targetPackage, kb);
        emitExtended(callback);
    }

    private void emitExtended(StatusCallback callback) {
        if (callback != null) {
            callback.onExtendedDiagnostics(
                lastActualPickerScreen, lastSearchSubmissionStatus, lastKeyboardState, lastCollectionVisibility
            );
        }
    }

    private PickAttemptResult buildSuccess(
        UiElementInfo element, String matchMethod, String strategyUsed, String pickerTab,
        int matchedCount, int dedupedCount, ActionOutcome picker, String detail
    ) {
        return new PickAttemptResult(true, element, matchMethod, strategyUsed, pickerTab,
            matchedCount, dedupedCount, false, picker, detail,
            lastActualPickerScreen, lastSearchSubmissionStatus, lastKeyboardState, lastCollectionVisibility);
    }

    private PickAttemptResult buildFail(
        String strategyUsed, String pickerTab, int matchedCount, int dedupedCount,
        boolean distinctDuplicates, ActionOutcome picker, String detail
    ) {
        return new PickAttemptResult(false, null, "", strategyUsed, pickerTab,
            matchedCount, dedupedCount, distinctDuplicates, picker, detail,
            lastActualPickerScreen, lastSearchSubmissionStatus, lastKeyboardState, lastCollectionVisibility);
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
        int limit = Math.min(outcome.elements.size(), 20);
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
