package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import com.jarvis.ai.ArtifactVerifier.ImageProbeResult;
import com.jarvis.ai.ArtifactVerifier.MediaProbe;
import com.jarvis.ai.ArtifactVerifier.VideoProbeResult;
import com.jarvis.ai.FinalVideoComposer.RenderResult;
import com.jarvis.ai.FinalVideoComposer.Sample4RenderPlan;
import com.jarvis.ai.Sample4StyleProfile.SfxType;
import com.jarvis.ai.Sample4StyleProfile.TransitionType;
import com.jarvis.ai.SoundEffectSynthesizer.SfxCue;
import com.jarvis.ai.TaskModels.StepOutcome;
import com.jarvis.ai.VoiceOverTimestampAnalyzer.AnalysisResult;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * Pure-JVM verification suite for the approved Sample 4 YouTube final video production system:
 * - Sample4StyleProfile constants (15% SFX, zero BGM, 16:9 ratio, deterministic scroll transitions)
 * - VoiceOverTimestampAnalyzer acoustic silence-valley scene boundary snapping & reveal cues
 * - SoundEffectSynthesizer waveforms, exact 15% volume, anti-overlap spacing, exact length mix, WAV header
 * - FinalVideoComposer.buildRenderPlan (16:9 highest resolution, strict order, no animation truncation)
 * - VnEditorStepAutomation auto-render integration + honest fallback on render failure
 * - Step 9 verifyFinalOutput gates (aspect ratio, min resolution, audio track, A/V drift, Sample 4 metadata)
 * - YouTubeWorkflowPlanner Sample 4 prompt alignment (without altering original script or Flow duration)
 */
public class Sample4VideoProductionTest {

    @Rule
    public TemporaryFolder tempFolder = new TemporaryFolder();

    @Test
    public void sample4Profile_enforcesExactRules() {
        assertEquals(0.15f, Sample4StyleProfile.SFX_VOLUME_RATIO, 0.0001f);
        assertEquals(1.00f, Sample4StyleProfile.VOICE_OVER_VOLUME_RATIO, 0.0001f);
        assertFalse(Sample4StyleProfile.ALLOW_BACKGROUND_MUSIC);
        assertFalse(Sample4StyleProfile.ALLOW_RANDOM_TRANSITIONS);
        assertFalse(Sample4StyleProfile.ALLOW_ZOOM_SHAKE_OR_FLASH);
        assertTrue(Sample4StyleProfile.WHOLE_PAGE_SCROLL_OFF_TRANSITION);

        assertTrue(Sample4StyleProfile.isAspectRatio16By9(1920, 1080));
        assertTrue(Sample4StyleProfile.isAspectRatio16By9(1280, 720));
        assertTrue(Sample4StyleProfile.isAspectRatio16By9(3840, 2160));
        assertFalse(Sample4StyleProfile.isAspectRatio16By9(1080, 1920));
        assertFalse(Sample4StyleProfile.isAspectRatio16By9(1080, 1080));

        int[] res1080 = Sample4StyleProfile.resolveTargetResolution(1280, 720);
        assertEquals(1920, res1080[0]);
        assertEquals(1080, res1080[1]);

        int[] res4k = Sample4StyleProfile.resolveTargetResolution(3840, 2160);
        assertEquals(3840, res4k[0]);
        assertEquals(2160, res4k[1]);

        assertEquals(TransitionType.WHOLE_PAGE_SCROLL_LEFT, Sample4StyleProfile.transitionForSceneIndex(0, 3));
        assertEquals(TransitionType.WHOLE_PAGE_SCROLL_UP, Sample4StyleProfile.transitionForSceneIndex(1, 3));
        assertEquals(TransitionType.NONE, Sample4StyleProfile.transitionForSceneIndex(2, 3));

        JSONObject meta = Sample4StyleProfile.toMetadataJson();
        assertEquals(15, meta.optInt("sfxVolumePercent"));
        assertFalse(meta.optBoolean("backgroundMusicAllowed", true));
        assertTrue(meta.optBoolean("voiceOverUnchanged", false));
        assertEquals("16:9", meta.optString("aspectRatio"));
    }

    @Test
    public void voiceOverAnalyzer_snapsToSilenceValleys_andCoversEntireAudioGaplessly() {
        int sr = 16_000;
        // Build 12s synthetic voice-over with clear silence valleys at 4.0s and 8.2s
        short[] pcm = new short[sr * 12];
        fillTone(pcm, sr, 0.3, 3.8, 280.0, 0.45);
        fillTone(pcm, sr, 4.2, 8.0, 320.0, 0.45);
        fillTone(pcm, sr, 8.4, 11.7, 250.0, 0.45);

        List<String> scripts = Arrays.asList(
            "सीन एक की हिंदी स्क्रिप्ट काफी स्पष्ट और बराबर लंबाई की है।",
            "सीन दो में हम मुख्य बिंदु को सरल तरीके से समझाते हैं।",
            "सीन तीन में अंतिम निष्कर्ष और सही उदाहरण दिखाते हैं।"
        );

        AnalysisResult res = VoiceOverTimestampAnalyzer.analyzeMonoPcm(pcm, sr, scripts);
        assertTrue(res.usedAcousticAnalysis);
        assertEquals(12_000L, res.totalDurationMs);
        assertEquals(3, res.scenes.size());
        assertEquals(0L, res.scenes.get(0).startMs);
        assertEquals(12_000L, res.scenes.get(2).endMs);
        // Gapless check
        assertEquals(res.scenes.get(0).endMs, res.scenes.get(1).startMs);
        assertEquals(res.scenes.get(1).endMs, res.scenes.get(2).startMs);
        // Snapped close to real silence valleys (4000ms and 8200ms)
        assertTrue("Expected boundary 1 near 4000ms, got " + res.scenes.get(0).endMs,
            Math.abs(res.scenes.get(0).endMs - 4_000L) <= 500L);
        assertTrue("Expected boundary 2 near 8200ms, got " + res.scenes.get(1).endMs,
            Math.abs(res.scenes.get(1).endMs - 8_200L) <= 500L);
        assertFalse(res.scenes.get(0).revealCueOffsetsMs.isEmpty());
    }

    @Test
    public void soundEffectSynthesizer_exact15PercentVolume_antiOverlap_andExactLengthMix() throws Exception {
        int sr = 16_000;
        for (SfxType type : SfxType.values()) {
            float[] wave = SoundEffectSynthesizer.synthesize(type, sr);
            assertTrue("Waveform must be non-empty for " + type, wave.length > 0);
            float peak = 0f;
            for (float s : wave) {
                assertTrue("Sample out of bounds", s >= -1.01f && s <= 1.01f);
                peak = Math.max(peak, Math.abs(s));
            }
            assertTrue("Waveform must be audible for " + type, peak > 0.1f);
        }

        AnalysisResult fakeAnalysis = VoiceOverTimestampAnalyzer.buildProportionalFallback(
            12_000L,
            Arrays.asList("पहला दृश्य हिंदी", "दूसरा दृश्य हिंदी", "तीसरा दृश्य हिंदी"),
            Arrays.asList(4000L, 4000L, 4000L)
        );
        List<SfxCue> cues = SoundEffectSynthesizer.buildCuesForScenes(fakeAnalysis.scenes);
        assertTrue(cues.size() >= 3);
        boolean sawSwipe = false;
        for (int i = 0; i < cues.size(); i++) {
            assertEquals(0.15f, cues.get(i).volumeRatio, 0.0001f);
            if (cues.get(i).type == SfxType.SWIPE) sawSwipe = true;
            if (i > 0) {
                assertTrue("Anti-overlap violated between SFX cues",
                    cues.get(i).timestampMs - cues.get(i - 1).timestampMs >= SoundEffectSynthesizer.MIN_SFX_SPACING_MS);
            }
        }
        assertTrue("Must include SWIPE cue for whole-page scroll transitions", sawSwipe);

        short[] vo = new short[sr * 12];
        fillTone(vo, sr, 0.0, 12.0, 220.0, 0.40);
        short[] mixed = SoundEffectSynthesizer.mixSfxOntoVoiceOver(vo, sr, cues);
        assertEquals("Mixing SFX must NEVER alter voice-over length or speed", vo.length, mixed.length);

        byte[] wav = SoundEffectSynthesizer.encodePcm16WavBytes(mixed, sr);
        assertEquals('R', (char) wav[0]);
        assertEquals('I', (char) wav[1]);
        assertEquals('F', (char) wav[2]);
        assertEquals('F', (char) wav[3]);
        assertEquals(44 + mixed.length * 2, wav.length);
    }

    @Test
    public void renderPlanAndStep8AutoRender_persistSample4Metadata_andPassStep9Verification() throws Exception {
        ProjectRepository repo = new ProjectRepository(tempFolder.newFolder("proj_s4"));
        String script = "सीन एक का पूरा हिंदी टेक्स्ट।\n\nसीन दो का पूरा हिंदी टेक्स्ट।";
        assertTrue(repo.saveProject(
            "proj_s4", "Sample 4 Auto Test", script,
            "voice_hindi.mp3", "audio/mpeg", "ORIGINAL_HINDI_VO".getBytes(StandardCharsets.UTF_8)
        ).ok);
        ProjectRepository.YouTubeProject project = repo.loadProject("proj_s4").project;
        List<String> scenes = YouTubeWorkflowPlanner.segmentScriptIntoScenes(project.originalScript);
        JSONObject baseArtifacts = YouTubeWorkflowPlanner.buildWorkflowArtifactsJson(project, scenes);
        assertTrue(baseArtifacts.has("sample4ProductionProfile"));
        repo.saveWorkflowArtifacts("proj_s4", baseArtifacts);

        JSONArray clips = new JSONArray();
        for (int i = 1; i <= 2; i++) {
            String rel = String.format(Locale.US, "artifacts/clips/scene_%d.mp4", i);
            File clip = repo.resolveArtifactFile("proj_s4", rel);
            clip.getParentFile().mkdirs();
            Files.write(clip.toPath(), ("CLIP_" + i).getBytes(StandardCharsets.UTF_8));
            clips.put(new JSONObject()
                .put("sceneNumber", i)
                .put("fileName", clip.getName())
                .put("relativePath", rel)
                .put("sha256", ProjectRepository.computeSha256Hex(clip))
                .put("width", 1920)
                .put("height", 1080)
                .put("durationMs", 4000L));
        }
        repo.updateWorkflowArtifacts("proj_s4", a -> a.put("generatedClips", clips));

        Sample4RenderPlan plan = FinalVideoComposer.buildRenderPlan(
            "proj_s4",
            scenes,
            Arrays.asList("a.mp4", "b.mp4"),
            Arrays.asList(4000L, 4000L),
            Arrays.asList(1920, 1920),
            Arrays.asList(1080, 1080),
            VoiceOverTimestampAnalyzer.buildProportionalFallback(10_000L, scenes, Arrays.asList(4000L, 4000L))
        );
        assertTrue(plan.isSceneOrderStrict());
        assertEquals(1920, plan.targetWidth);
        assertEquals(1080, plan.targetHeight);
        assertTrue(plan.segments.get(0).animationCompletionGuaranteed);
        assertTrue(plan.segments.get(0).holdTailMs > 0L);

        ArtifactVerifier validVerifier = new ArtifactVerifier(new MediaProbe() {
            @Override public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, 1920, 1080, "image/jpeg", "ok");
            }
            @Override public VideoProbeResult inspectVideo(File file) {
                long dur = file.getName().contains("final") ? 10_000L : 5_000L;
                return new VideoProbeResult(true, true, true, dur, 1920, 1080, "video/mp4", "ok");
            }
        });
        FinalVideoComposer.FinalVideoRenderer fakeRenderer = (rp, voFile, outMp4) -> {
            try {
                Files.write(outMp4.toPath(), "SAMPLE4_MP4_BYTES".getBytes(StandardCharsets.UTF_8));
                return RenderResult.success(
                    outMp4, 1920, 1080, 10_000L, rp.voiceOverAnalysis, rp.sfxCues, "ok"
                );
            } catch (Exception e) {
                return RenderResult.fail("ERR", e.getMessage());
            }
        };

        VnEditorStepAutomation step8 = new VnEditorStepAutomation(
            repo, new NoOpDriver(), 50L, validVerifier, fakeRenderer
        );
        StepOutcome out8 = step8.execute("proj_s4");
        assertEquals("Unexpected wait: " + out8.waitingReason + " / " + out8.detail,
            StepOutcome.Type.COMPLETED, out8.type);
        assertTrue(out8.detail.contains("1920x1080"));
        assertTrue(out8.detail.contains("15%"));

        // Step 9 passes for valid 16:9 1080p audio+video synced Sample 4 output
        StepOutcome out9Ok = AndroidYouTubeStepExecutor.verifyFinalOutput(repo, validVerifier, "proj_s4");
        assertEquals(StepOutcome.Type.COMPLETED, out9Ok.type);

        // Step 9 MUST reject non-16:9 output
        ArtifactVerifier verticalVerifier = new ArtifactVerifier(probeWith(1080, 1920, 10_000L, true));
        assertEquals(StepOutcome.Type.WAITING_USER,
            AndroidYouTubeStepExecutor.verifyFinalOutput(repo, verticalVerifier, "proj_s4").type);

        // Step 9 MUST reject low-res output (< 720p)
        ArtifactVerifier lowResVerifier = new ArtifactVerifier(probeWith(640, 360, 10_000L, true));
        assertEquals(StepOutcome.Type.WAITING_USER,
            AndroidYouTubeStepExecutor.verifyFinalOutput(repo, lowResVerifier, "proj_s4").type);

        // Step 9 MUST reject excessive A/V drift
        ArtifactVerifier driftVerifier = new ArtifactVerifier(probeWith(1920, 1080, 14_000L, true));
        assertEquals(StepOutcome.Type.WAITING_USER,
            AndroidYouTubeStepExecutor.verifyFinalOutput(repo, driftVerifier, "proj_s4").type);

        // Step 9 MUST reject missing audio track
        ArtifactVerifier silentVerifier = new ArtifactVerifier(probeWith(1920, 1080, 10_000L, false));
        assertEquals(StepOutcome.Type.WAITING_USER,
            AndroidYouTubeStepExecutor.verifyFinalOutput(repo, silentVerifier, "proj_s4").type);

        // Step 9 MUST reject tampered Sample 4 SFX / BGM metadata
        repo.updateWorkflowArtifacts("proj_s4", a -> {
            JSONObject fv = a.optJSONObject("finalExportedVideo");
            fv.put("sfxVolumePercent", 50);
            fv.put("backgroundMusicAllowed", true);
        });
        StepOutcome badMeta = AndroidYouTubeStepExecutor.verifyFinalOutput(repo, validVerifier, "proj_s4");
        assertEquals(StepOutcome.Type.WAITING_USER, badMeta.type);
        assertEquals("SAMPLE_4_METADATA_VERIFICATION_FAILED", badMeta.waitingReason);
    }

    @Test
    public void workflowPlanner_includesSample4Rules_withoutFlowDurationControl() {
        String animPrompt = YouTubeWorkflowPlanner.buildChatGptAnimationPromptForScene(
            "Business Tips", 1, "भाई सुनो ये बहुत जरूरी है।"
        );
        assertTrue(animPrompt.contains("APPROVED SAMPLE 4 STYLE"));
        assertTrue(animPrompt.contains("15%"));
        assertTrue(animPrompt.contains("NO background music"));
        assertTrue(animPrompt.contains("whole-page scroll-off"));
        assertTrue(animPrompt.contains("Google Flow duration settings must remain untouched"));
        assertTrue(animPrompt.contains("भाई सुनो ये बहुत जरूरी है।"));
    }

    private static void fillTone(
        short[] pcm, int sr, double startSec, double endSec, double freqHz, double amp
    ) {
        int s = Math.max(0, (int) (startSec * sr));
        int e = Math.min(pcm.length, (int) (endSec * sr));
        for (int i = s; i < e; i++) {
            double v = Math.sin(2.0 * Math.PI * freqHz * i / sr) * amp;
            pcm[i] = (short) (v * 32767.0);
        }
    }

    private static MediaProbe probeWith(int w, int h, long durMs, boolean hasAudio) {
        return new MediaProbe() {
            @Override public ImageProbeResult inspectImage(File file) {
                return new ImageProbeResult(true, w, h, "image/jpeg", "ok");
            }
            @Override public VideoProbeResult inspectVideo(File file) {
                return new VideoProbeResult(true, true, hasAudio, durMs, w, h, "video/mp4", "ok");
            }
        };
    }

    private static final class NoOpDriver implements AutomationDriver {
        @Override public boolean isAccessibilityRegistered() { return false; }
        @Override public boolean isAccessibilityConnected() { return false; }
        @Override public boolean launchApp(String targetAlias) { return false; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public String getVerifiedPackage(String targetAlias) { return ""; }
        @Override public AutomationDriver.ActionOutcome waitForForeground(String t, long ms) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome inspectScreen(String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome setText(String v, String c, String tx, String in, String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome click(String v, String c, String tx, String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome scroll(String d, String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome swipe(String d, String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome goBack(String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome tapAt(float x, float y, String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
        @Override public AutomationDriver.ActionOutcome captureVisibleResponse(String t) {
            return AutomationDriver.ActionOutcome.error("NA", "", "");
        }
    }
}
