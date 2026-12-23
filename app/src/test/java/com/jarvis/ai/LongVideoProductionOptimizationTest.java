package com.jarvis.ai;

import static org.junit.Assert.*;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class LongVideoProductionOptimizationTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void editPlan_133Scenes_20Minutes_preservesExactScriptAndSample4Invariants() {
        int sceneCount = 133;
        long totalDurationMs = 20L * 60L * 1000L; // 20 minutes
        List<String> scripts = new ArrayList<>(sceneCount);
        List<Long> clipLengths = new ArrayList<>(sceneCount);
        for (int i = 1; i <= sceneCount; i++) {
            scripts.add("दृश्य " + i + ": भाई सुनो, हर कदम पर साफ हिंदी टेक्स्ट और ₹" + (i * 100) + " की गणना दिखाओ।");
            clipLengths.add(8000L);
        }
        LocalFinalEditPlan plan = LocalFinalEditPlan.create(scripts, clipLengths, totalDurationMs);
        assertEquals(sceneCount, plan.scenes.size());
        assertEquals(0L, plan.scenes.get(0).start);
        assertEquals(totalDurationMs, plan.scenes.get(sceneCount - 1).end);

        // Verify contiguous non-overlapping timeline and fast binary-search cueAt lookup.
        long prevEnd = 0L;
        StringBuilder reconstructed = new StringBuilder();
        for (LocalFinalEditPlan.Cue cue : plan.cues) {
            assertEquals(prevEnd, cue.start);
            assertTrue(cue.end > cue.start);
            assertEquals(cue, plan.cueAt(cue.start));
            assertEquals(cue, plan.cueAt((cue.start + cue.end) / 2));
            prevEnd = cue.end;
            if (reconstructed.length() > 0) reconstructed.append(' ');
            reconstructed.append(cue.text);
        }
        assertEquals(totalDurationMs, prevEnd);
        assertNull(plan.cueAt(-1L));
        assertNull(plan.cueAt(totalDurationMs));
        assertEquals(String.join(" ", scripts), reconstructed.toString());

        // Verify Sample 4 rules: exact 15% SFX, zero BGM, 1920x1080 / 16:9.
        assertEquals(0.15f, Sample4StyleProfile.SFX_VOLUME_RATIO, 0.0001f);
        assertFalse(Sample4StyleProfile.ALLOW_BACKGROUND_MUSIC);
        assertEquals(1920, Sample4StyleProfile.PREFERRED_EXPORT_WIDTH);
        assertEquals(1080, Sample4StyleProfile.PREFERRED_EXPORT_HEIGHT);
        assertTrue(Sample4StyleProfile.isAspectRatio16By9(1920, 1080));

        List<SoundEffectSynthesizer.SfxCue> sfx = LocalFinalVideoService.buildSample4SfxCues(plan);
        assertFalse(sfx.isEmpty());
        for (int i = 0; i < sfx.size(); i++) {
            assertEquals(0.15f, sfx.get(i).volumeRatio, 0.0001f);
            if (i > 0) {
                assertTrue(sfx.get(i).timestampMs - sfx.get(i - 1).timestampMs >= SoundEffectSynthesizer.MIN_SFX_SPACING_MS);
            }
        }
    }

    @Test
    public void localImageClipService_idempotentResumeAndStaleTempCleanup() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.newFolder("projects"));
        String projectId = "long-video-resume";
        assertTrue(repo.saveProject(projectId, "Long", "भाई सुनो…", "voice.mp3", "audio/mpeg", new byte[]{1, 2, 3}).ok);
        assertTrue(repo.updateWorkflowArtifacts(projectId, a -> {
            a.put("googleFlowVideoMode", LocalImageAnimationPlan.MODE);
        }));

        File sourceImg = temp.newFile("scene_113.png");
        Files.write(sourceImg.toPath(), "source-113".getBytes(StandardCharsets.UTF_8));
        String sourceSha = ProjectRepository.computeSha256Hex(sourceImg);

        File scratch = temp.newFolder("scratch");
        File stale = new File(scratch, "jarvis-local-old.mp4");
        Files.write(stale.toPath(), new byte[]{0, 1});
        assertTrue(stale.setLastModified(System.currentTimeMillis() - 60L * 60L * 1000L));
        File fresh = new File(scratch, "jarvis-local-fresh.mp4");
        Files.write(fresh.toPath(), new byte[]{2, 3});
        assertTrue(fresh.setLastModified(System.currentTimeMillis()));

        ArtifactVerifier verifier = new ArtifactVerifier(new ArtifactVerifier.MediaProbe() {
            @Override public ArtifactVerifier.ImageProbeResult inspectImage(File f) {
                return new ArtifactVerifier.ImageProbeResult(true, 1280, 720, "image/png", "ok");
            }
            @Override public ArtifactVerifier.VideoProbeResult inspectVideo(File f) {
                return new ArtifactVerifier.VideoProbeResult(true, true, false, 6000L, 1280, 720, "video/mp4", "ok");
            }
        });

        int[] encodeCalls = {0};
        LocalImageClipService svc = new LocalImageClipService(repo, verifier, scratch, (src, dst, sec) -> {
            encodeCalls[0]++;
            Files.write(dst.toPath(), ("encoded-" + sec).getBytes(StandardCharsets.UTF_8));
        });

        assertTrue(svc.renderAndSave(projectId, 113, sourceImg, sourceSha, 6).verified);
        assertEquals(1, encodeCalls[0]);
        assertFalse("Stale temp file should be deleted", stale.exists());
        assertTrue("Fresh active temp file should remain", fresh.exists());

        // Second call on Resume with identical source SHA must reuse verified clip without re-encoding.
        assertTrue(svc.renderAndSave(projectId, 113, sourceImg, sourceSha, 6).verified);
        assertEquals(1, encodeCalls[0]);
        JSONObject art = repo.loadWorkflowArtifacts(projectId);
        assertEquals(1, art.getJSONArray("generatedClips").length());
        assertEquals(113, art.getJSONArray("generatedClips").getJSONObject(0).getInt("sceneNumber"));
    }
}
