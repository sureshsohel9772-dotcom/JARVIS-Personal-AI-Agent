package com.jarvis.ai;

import static org.junit.Assert.*;
import com.jarvis.ai.AutomationDriver.ActionOutcome;
import com.jarvis.ai.AutomationDriver.UiElementInfo;
import com.jarvis.ai.FlowPickerVisualMatcher.CandidateThumbnail;
import com.jarvis.ai.FlowPickerVisualMatcher.ImageSignature;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class FlowPickerSingletonRecoveryTest {
    private static final String FOLDER = "youtube_project_20_1_mxvw447z_681b31";
    private static final String NAME = "JARVIS_Flow_Scene_0001.jpg";
    private static final String PKG = "com.google.android.photopicker";

    private static UiElementInfo node(String id, String cls, String text, String desc,
        boolean clickable, boolean scrollable, int l, int t, int r, int b) {
        return new UiElementInfo(id, cls, desc, text, "", clickable, false, scrollable, true, l, t, r, b);
    }
    private static List<UiElementInfo> grid(String title, boolean clickableTitle) {
        return new ArrayList<>(Arrays.asList(
            node("root", "ViewGroup", "", "", false, false, 0, 0, 1080, 2400),
            node("album_title", "TextView", title, "", clickableTitle, false, 60, 100, 1040, 180),
            node("handle", "View", "", "Drag handle", false, false, 490, 50, 590, 70),
            node("media_grid", "ImageView", "", "Photo taken on 20 Dec 2026 8:45 pm", true, false, 10, 210, 350, 550)
        ));
    }
    @Test public void compactAlbumWithoutBackClassifiesAndFindsDateLabeledTile() {
        List<UiElementInfo> nodes = grid(FOLDER, false);
        assertEquals(UiCheckHelper.PickerTab.PROJECT_FOLDER, UiCheckHelper.detectPickerCurrentTab(nodes, PKG, FOLDER));
        UiElementInfo photo = UiCheckHelper.findSingletonProjectPhoto(nodes, FOLDER);
        assertNotNull(photo);
        assertEquals(10, photo.left);
        assertEquals(210, photo.top);
        assertTrue(photo.viewId.isEmpty());
        assertTrue(photo.contentDesc.isEmpty());
    }
    @Test public void unrelatedOrGenericFolderCannotUseSingletonProof() {
        assertNull(UiCheckHelper.findSingletonProjectPhoto(grid("Camera", false), FOLDER));
        assertNull(UiCheckHelper.findSingletonProjectPhoto(grid("JARVIS_Flow", false), FOLDER));
        assertNull(UiCheckHelper.findSingletonProjectPhoto(grid(FOLDER, true), FOLDER));
    }
    @Test public void secondTileOrRootTabsDisallowSingleton() {
        List<UiElementInfo> nodes = grid(FOLDER, false);
        nodes.add(node("media_grid", "ImageView", "", "Photo taken on 20 Dec 2026 8:45 pm", true, false, 360, 210, 700, 550));
        assertNull(UiCheckHelper.findSingletonProjectPhoto(nodes, FOLDER));
        nodes = grid(FOLDER, false);
        nodes.add(node("photos_tab", "TextView", "Photos", "", true, false, 10, 590, 300, 650));
        assertNull(UiCheckHelper.findSingletonProjectPhoto(nodes, FOLDER));
    }
    @Test public void inventoryProofSelectsViaCoordinateInsteadOfRepeatedGridId() {
        PickerDriver d = new PickerDriver(grid(FOLDER, false));
        FlowPhotoPickerNavigator nav = new FlowPhotoPickerNavigator(d, 10L, 200L,
            (name, folder) -> NAME.equals(name) && FOLDER.equals(folder));
        FlowPhotoPickerNavigator.PickAttemptResult found = nav.locateExactSceneImage(
            d.screen, 1, NAME, FOLDER, "/verified.webp", "sha", null);
        assertTrue(found.detail, found.found);
        assertEquals("VERIFIED_SINGLETON_PROJECT_FOLDER", found.matchMethod);
        assertTrue(nav.clickPickerElement(found.element).ok);
        assertEquals(1, d.taps);
        assertEquals(180f, d.x, 0.01f);
        assertEquals(380f, d.y, 0.01f);
    }
    @Test public void unprovenInventoryCannotChooseAVisiblePhoto() {
        PickerDriver d = new PickerDriver(grid(FOLDER, false));
        FlowPhotoPickerNavigator nav = new FlowPhotoPickerNavigator(d, 10L, 200L, (name, folder) -> false);
        FlowPhotoPickerNavigator.PickAttemptResult found = nav.locateExactSceneImage(
            d.screen, 1, NAME, FOLDER, "/verified.webp", "sha", null);
        assertFalse(found.found);
        assertEquals(0, d.taps);
    }
    @Test public void variantsRankEachTileOnceAndKeepAmbiguityGate() {
        int[] source = new int[64 * 64];
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++)
            source[y * 64 + x] = ((x * 13 + y * 7) % 47 < 15) ? 0xff20385d : 0xfff5faff;
        ImageSignature ref = FlowPickerVisualMatcher.computeSignature(source, 64, 64);
        ImageSignature inset = FlowPickerVisualMatcher.computeInsetSignature(source, 64, 64, .07);
        UiElementInfo one = grid(FOLDER, false).get(3);
        UiElementInfo two = node("media_grid", "ImageView", "", "Photo taken on 20 Dec 2026 8:46 pm", true, false, 360, 210, 700, 550);
        CandidateThumbnail matched = new CandidateThumbnail(one, inset, Arrays.asList(ref, ref));
        assertTrue(FlowPickerVisualMatcher.findUniqueThumbnailMatch(
            Arrays.asList(matched), Arrays.asList(ref, inset), .80, .06).matched);
        CandidateThumbnail identical = new CandidateThumbnail(two, ref);
        FlowPickerVisualMatcher.MatchResult ambiguous = FlowPickerVisualMatcher.findUniqueThumbnailMatch(
            Arrays.asList(matched, identical), Arrays.asList(ref, inset), .80, .06);
        assertFalse(ambiguous.matched);
        assertTrue(ambiguous.ambiguous);
        assertEquals(2, ambiguous.candidateCount);
    }

    private static final class PickerDriver implements AutomationDriver {
        final ActionOutcome screen;
        int taps; float x, y;
        PickerDriver(List<UiElementInfo> nodes) { screen = ActionOutcome.inspection("album", PKG, nodes); }
        private ActionOutcome no() { return ActionOutcome.error("NA", "", PKG); }
        @Override public boolean isAccessibilityRegistered() { return true; }
        @Override public boolean isAccessibilityConnected() { return true; }
        @Override public boolean launchApp(String a) { return false; }
        @Override public boolean launchUrl(String u, String a) { return false; }
        @Override public ActionOutcome waitForForeground(String a, long t) { return screen; }
        @Override public ActionOutcome inspectScreen(String a) { return screen; }
        @Override public ActionOutcome setText(String v, String c, String tx, String in, String a) { return no(); }
        @Override public ActionOutcome click(String v, String c, String tx, String a) { return no(); }
        @Override public ActionOutcome scroll(String d, String a) { return no(); }
        @Override public ActionOutcome swipe(String d, String a) { return no(); }
        @Override public ActionOutcome goBack(String a) { return no(); }
        @Override public ActionOutcome tapAt(float tx, float ty, String a) {
            taps++; x = tx; y = ty; return ActionOutcome.success("tap", PKG);
        }
        @Override public ActionOutcome captureVisibleResponse(String a) { return no(); }
        @Override public String getVerifiedPackage(String a) { return PKG; }
    }
}
