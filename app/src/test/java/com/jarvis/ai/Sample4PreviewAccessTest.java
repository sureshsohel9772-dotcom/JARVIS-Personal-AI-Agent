package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Regression tests for Version 1013 Preview Video Access:
 * - Safe preview filename validation & duplicate prevention key
 * - MediaStore Movies/JARVIS/Previews/ target path
 * - Existing preview discovery (including JARVIS_Preview_V1012_1798049216176.mp4)
 * - Strict cross-project isolation
 * - AndroidManifest / FileProvider XML / dashboard UI contract
 */
public class Sample4PreviewAccessTest {

    @Rule
    public TemporaryFolder tmp = new TemporaryFolder();

    private static File resolveProjectRoot() {
        File cwd = new File(".").getAbsoluteFile();
        if (cwd.getName().equals(".")) cwd = cwd.getParentFile();
        if (new File(cwd, "app/src/main/AndroidManifest.xml").isFile()) return cwd;
        if (new File(cwd, "src/main/AndroidManifest.xml").isFile()) {
            File parent = cwd.getParentFile();
            if (parent != null && new File(parent, "app/src/main/AndroidManifest.xml").isFile()) {
                return parent;
            }
        }
        File parent = cwd.getParentFile();
        if (parent != null && new File(parent, "app/src/main/AndroidManifest.xml").isFile()) {
            return parent;
        }
        return cwd;
    }

    private static void writeBytes(File f, byte[] data) throws Exception {
        File parent = f.getParentFile();
        if (parent != null) parent.mkdirs();
        try (FileOutputStream out = new FileOutputStream(f)) {
            out.write(data);
        }
    }

    @Test
    public void validatesSafePreviewFileNamesAndRejectsTraversal() {
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName(
            Sample4PreviewAccessService.KNOWN_V1012_PREVIEW));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName(
            "JARVIS_Preview_V1013_1798049999999.mp4"));
        assertTrue(Sample4PreviewGalleryPublisher.isValidPreviewFileName(
            "JARVIS_Preview_test-1.2.mp4"));

        assertFalse(Sample4PreviewGalleryPublisher.isValidPreviewFileName(""));
        assertFalse(Sample4PreviewGalleryPublisher.isValidPreviewFileName(null));
        assertFalse(Sample4PreviewGalleryPublisher.isValidPreviewFileName("../JARVIS_Preview_V1012_1798049216176.mp4"));
        assertFalse(Sample4PreviewGalleryPublisher.isValidPreviewFileName("sub/JARVIS_Preview_V1012_1798049216176.mp4"));
        assertFalse(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_bad\\name.mp4"));
        assertFalse(Sample4PreviewGalleryPublisher.isValidPreviewFileName("JARVIS_Preview_not_video.txt"));
        assertFalse(Sample4PreviewGalleryPublisher.isValidPreviewFileName("unrelated_video.mp4"));
    }

    @Test
    public void galleryFolderAndDuplicateKeyMatchScopedStorageContract() {
        assertEquals("Movies/JARVIS/Previews/", Sample4PreviewGalleryPublisher.FOLDER);
        assertEquals("video/mp4", Sample4PreviewGalleryPublisher.MIME_TYPE);

        String k1 = Sample4PreviewGalleryPublisher.duplicateKey(
            "JARVIS_Preview_V1012_1798049216176.mp4",
            "ABCDEF0123456789"
        );
        String k2 = Sample4PreviewGalleryPublisher.duplicateKey(
            " JARVIS_Preview_V1012_1798049216176.mp4 ",
            "abcdef0123456789"
        );
        assertEquals(k1, k2);
        assertTrue(k1.startsWith("Movies/JARVIS/Previews/"));
    }

    @Test
    public void discoversExistingV1012PreviewAndSortsNewestFirst() throws Exception {
        File previewsDir = tmp.newFolder("project_a", "artifacts", "previews");
        File older = new File(previewsDir, "JARVIS_Preview_V1012_1798049216176.mp4");
        File newer = new File(previewsDir, "JARVIS_Preview_V1013_1798050000000.mp4");
        File empty = new File(previewsDir, "JARVIS_Preview_V1013_1798051111111.mp4");
        File text = new File(previewsDir, "notes.txt");

        writeBytes(older, new byte[]{1, 2, 3, 4});
        writeBytes(newer, new byte[]{5, 6, 7, 8});
        writeBytes(empty, new byte[]{});
        writeBytes(text, "hello".getBytes(StandardCharsets.UTF_8));

        List<File> found = Sample4PreviewAccessService.listProjectPreviewFiles(previewsDir);
        assertEquals(2, found.size());
        assertEquals(newer.getName(), found.get(0).getName());
        assertEquals(older.getName(), found.get(1).getName());
    }

    @Test
    public void isolatesPreviewsAcrossProjectsAndHandlesMissingDir() throws Exception {
        File projA = tmp.newFolder("projA", "artifacts", "previews");
        File projB = tmp.newFolder("projB", "artifacts", "previews");
        File missing = new File(tmp.getRoot(), "projC/artifacts/previews");

        writeBytes(new File(projA, Sample4PreviewAccessService.KNOWN_V1012_PREVIEW), new byte[]{9, 9, 9});
        writeBytes(new File(projB, "JARVIS_Preview_V1013_1800000000000.mp4"), new byte[]{1, 2, 3});

        List<File> listA = Sample4PreviewAccessService.listProjectPreviewFiles(projA);
        List<File> listB = Sample4PreviewAccessService.listProjectPreviewFiles(projB);
        List<File> listMissing = Sample4PreviewAccessService.listProjectPreviewFiles(missing);

        assertEquals(1, listA.size());
        assertEquals(Sample4PreviewAccessService.KNOWN_V1012_PREVIEW, listA.get(0).getName());
        assertEquals(1, listB.size());
        assertEquals("JARVIS_Preview_V1013_1800000000000.mp4", listB.get(0).getName());
        assertTrue(listMissing.isEmpty());
        assertTrue(Sample4PreviewAccessService.listProjectPreviewFiles(null).isEmpty());
    }

    @Test
    public void manifestFileProviderAndDashboardButtonsAreProperlyConfigured() throws Exception {
        File root = resolveProjectRoot();
        String manifest = new String(
            Files.readAllBytes(new File(root, "app/src/main/AndroidManifest.xml").toPath()),
            StandardCharsets.UTF_8);
        String filePaths = new String(
            Files.readAllBytes(new File(root, "app/src/main/res/xml/jarvis_file_paths.xml").toPath()),
            StandardCharsets.UTF_8);
        String assetHtml = new String(
            Files.readAllBytes(new File(root, "app/src/main/assets/index.html").toPath()),
            StandardCharsets.UTF_8);

        assertTrue(manifest.contains("PreviewVideoPlayerActivity"));
        assertTrue(manifest.contains("androidx.core.content.FileProvider"));
        assertTrue(manifest.contains(Sample4PreviewAccessService.FILE_PROVIDER_AUTHORITY));
        assertTrue(manifest.contains("android.intent.action.SEND"));
        assertTrue(manifest.contains("video/mp4"));
        assertTrue(filePaths.contains("jarvis_projects/"));

        int statusIdx = assetHtml.indexOf("id=\"sample3dPreviewStatus\"");
        int playIdx = assetHtml.indexOf("▶ Play Preview");
        int shareIdx = assetHtml.indexOf("📤 Share Preview");
        int saveIdx = assetHtml.indexOf("💾 Save to Gallery");
        assertTrue(statusIdx > 0);
        assertTrue(playIdx > statusIdx);
        assertTrue(shareIdx > playIdx);
        assertTrue(saveIdx > shareIdx);
        assertTrue(assetHtml.contains("getLatestPreview"));
        assertTrue(assetHtml.contains("playPreview"));
        assertTrue(assetHtml.contains("sharePreview"));
        assertTrue(assetHtml.contains("savePreviewToGallery"));
    }
}
