package com.jarvis.ai;

import static org.junit.Assert.*;

import com.jarvis.ai.TaskModels.LiveDiagnostics;
import com.jarvis.ai.TaskModels.StepOutcome;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/**
 * JARVIS V1544 regression suite covering real Moto G96 5G (Android 16) WhatsApp Clone bugs:
 * - Resume while com.jarvis.ai stays foreground (never fake WHATSAPP_CLONE_AUTO_ACTIVE success)
 * - Stale auto-state detection & recovery (STALE_AUTO_STATE_RECOVERED)
 * - Secondary profile discovery, launch, delayed foreground verification & retries
 * - Android 16 cross-profile restriction (never accidentally launch personal WhatsApp)
 * - Wrong conversation rejection & duplicate prompt prevention
 * - Scene 55/132 recovery preserving all 54 verified images
 * - Native Meta AI <-> WhatsApp Clone mode isolation
 * - Complete Step 6 -> JARVIS internal Sample 4 animation transition (no Google Flow)
 */
public class WhatsAppCloneV1544LaunchAndContinuationTest {

    @Rule
    public TemporaryFolder temp = new TemporaryFolder();

    @Test
    public void resumeWhileJarvisStaysForegroundNeverReportsFakeCloneAutoActiveSuccess() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String projectId = "v1544_scene55_jarvis_fg";
        JSONArray prompts = seedProjectWithVerifiedImages(repo, projectId, 132, 54, true, true);
        ArtifactVerifier verifier = alwaysValidImageVerifier();

        MetaAiStepAutomation automation = new MetaAiStepAutomation(repo, new NoOpDriver(), verifier);
        automation.setCloneAutoLauncher((pid, scene, prompt) -> {
            assertEquals(55, scene);
            assertEquals(prompts.optString(54), prompt);
            return new MetaAiStepAutomation.CloneAutoLaunchResult(
                true,
                WhatsAppCloneSceneAssist.STAGE_AUTO_MODE_ACTIVE,
                "",
                "",
                "Stale WAITING_CHAT returned while com.jarvis.ai stayed foreground.",
                "", "", "",
                "AUTO_MODE_ACTIVE",
                "com.whatsapp",
                "com.jarvis.ai",
                1,
                54,
                false,
                true,
                false,
                true,
                false,
                WhatsAppCloneLauncher.EVENT_DISCOVERY_STARTED + " > " + WhatsAppCloneLauncher.EVENT_LAUNCH_ATTEMPTED
            );
        });

        AtomicReference<LiveDiagnostics> diagRef = new AtomicReference<>();
        StepOutcome outcome = automation.execute(projectId, 1, diagRef::set);

        assertEquals(StepOutcome.Type.WAITING_USER, outcome.type);
        assertEquals(WhatsAppCloneLauncher.REASON_STAYED_BACKGROUND, outcome.waitingReason);
        assertNotEquals(MetaAiSourcePolicy.CLONE_AUTO_WAIT_REASON, outcome.waitingReason);
        LiveDiagnostics d = diagRef.get();
        assertNotNull(d);
        assertEquals("whatsapp_clone_auto", d.expectedTargetApp);
        assertEquals("com.whatsapp", d.resolvedTargetPackage);
        assertEquals("com.jarvis.ai", d.actualForegroundApp);
        assertEquals(55, d.currentScene);
        assertEquals(54, d.verifiedImageCount);
        assertEquals("CLONE_AUTO_ATTENTION", d.downloadDetectionStatus);
        assertTrue(d.lastSuccessfulUiTransition.contains(WhatsAppCloneLauncher.EVENT_STALE_AUTO_STATE_RECOVERED));
        // All 54 verified images remain untouched.
        assertEquals(54, repo.loadWorkflowArtifacts(projectId).getJSONArray("generatedImages").length());
    }

    @Test
    public void staleSessionRecoveryDetectsIdleWrongProjectWrongSceneAndJarvisForegroundOnResume() {
        // Active healthy session on same project/scene in WhatsApp -> NOT stale.
        assertFalse(WhatsAppCloneLauncher.isStaleSession(
            true, "projA", 55, 10_000L, "projA", 55, "com.whatsapp", 11_000L, 12_000L, 2_500L
        ));
        // Not running -> NOT stale.
        assertFalse(WhatsAppCloneLauncher.isStaleSession(
            false, "projA", 55, 0L, "projA", 55, "com.jarvis.ai", 50_000L, 12_000L, 2_500L
        ));
        // Heartbeat idle >= 12s -> STALE.
        assertTrue(WhatsAppCloneLauncher.isStaleSession(
            true, "projA", 55, 10_000L, "projA", 55, "com.whatsapp", 22_001L, 12_000L, 2_500L
        ));
        // Different project -> STALE.
        assertTrue(WhatsAppCloneLauncher.isStaleSession(
            true, "projOld", 12, 10_000L, "projA", 55, "com.whatsapp", 10_500L, 12_000L, 2_500L
        ));
        // Different scene -> STALE.
        assertTrue(WhatsAppCloneLauncher.isStaleSession(
            true, "projA", 54, 10_000L, "projA", 55, "com.whatsapp", 10_500L, 12_000L, 2_500L
        ));
        // Resume while com.jarvis.ai stayed foreground beyond startup grace -> STALE.
        assertTrue(WhatsAppCloneLauncher.isStaleSession(
            true, "projA", 55, 10_000L, "projA", 55, "com.jarvis.ai", 12_600L, 12_000L, 2_500L
        ));
        // Within initial 2.5s startup grace -> NOT stale yet.
        assertFalse(WhatsAppCloneLauncher.isStaleSession(
            true, "projA", 55, 10_000L, "projA", 55, "com.jarvis.ai", 11_000L, 12_000L, 2_500L
        ));
    }

    @Test
    public void cloneInstalledInSecondaryProfileLaunchesAndVerifiesDelayedForeground() throws Exception {
        WhatsAppCloneLauncher.ProfileTarget primary = new WhatsAppCloneLauncher.ProfileTarget(
            "com.whatsapp", "com.whatsapp.Main", 0L, true, "WhatsApp", "primary", null, null);
        WhatsAppCloneLauncher.ProfileTarget clone = new WhatsAppCloneLauncher.ProfileTarget(
            "com.whatsapp", "com.whatsapp.Main", 10L, false, "WhatsApp (Clone)", "clone_u10", null, null);

        AtomicReference<String> launchedTag = new AtomicReference<>("");
        AtomicInteger fgPolls = new AtomicInteger();
        List<String> events = new ArrayList<>();

        WhatsAppCloneLauncher.LaunchOutcome out = WhatsAppCloneLauncher.discoverAndLaunch(
            55,
            2,
            2000L,
            200L,
            () -> new WhatsAppCloneLauncher.DiscoveryReport(Arrays.asList(primary, clone), 2, false, ""),
            target -> {
                launchedTag.set(target.profileTag);
                return WhatsAppCloneLauncher.StartResult.ok("dispatched");
            },
            new WhatsAppCloneLauncher.ForegroundProbe() {
                @Override public String foregroundPackage() {
                    int n = fgPolls.incrementAndGet();
                    // First 2 polls still com.jarvis.ai, then delayed launch brings WhatsApp Clone foreground.
                    return n <= 3 ? "com.jarvis.ai" : "com.whatsapp";
                }
                @Override public boolean hasActiveWhatsAppWindow() { return fgPolls.get() > 3; }
                @Override public String windowInfo() { return fgPolls.get() > 3 ? "pkg=com.whatsapp,winId=42" : "pkg=com.jarvis.ai"; }
            },
            ms -> {},
            (e, detail) -> events.add(e)
        );

        assertTrue(out.foregroundVerified);
        assertTrue(out.launchAttempted);
        assertFalse(out.profileRestricted);
        assertEquals("clone_u10", launchedTag.get());
        assertEquals("com.whatsapp", out.targetPackage);
        assertEquals("com.whatsapp", out.actualForegroundPackage);
        assertEquals(1, out.retryCount);
        assertEquals("", out.failureReason);
        assertEquals(Arrays.asList(
            WhatsAppCloneLauncher.EVENT_DISCOVERY_STARTED,
            WhatsAppCloneLauncher.EVENT_TARGET_VERIFIED,
            WhatsAppCloneLauncher.EVENT_LAUNCH_ATTEMPTED,
            WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED
        ), events);
    }

    @Test
    public void android16CrossProfileRestrictionsNeverLaunchPersonalWhatsApp() throws Exception {
        WhatsAppCloneLauncher.ProfileTarget primaryOnly = new WhatsAppCloneLauncher.ProfileTarget(
            "com.whatsapp", "com.whatsapp.Main", 0L, true, "WhatsApp", "primary", null, null);
        AtomicBoolean starterCalled = new AtomicBoolean(false);
        List<String> events1 = new ArrayList<>();

        WhatsAppCloneLauncher.LaunchOutcome hiddenProfile = WhatsAppCloneLauncher.discoverAndLaunch(
            55, 2, 1000L, 100L,
            () -> new WhatsAppCloneLauncher.DiscoveryReport(Collections.singletonList(primaryOnly), 1, false, ""),
            t -> { starterCalled.set(true); return WhatsAppCloneLauncher.StartResult.ok("should not run"); },
            fixedFg("com.jarvis.ai", false),
            ms -> {},
            (e, d) -> events1.add(e)
        );
        assertFalse(hiddenProfile.foregroundVerified);
        assertTrue(hiddenProfile.profileRestricted);
        assertFalse("Personal WhatsApp must NEVER be launched in clone mode!", starterCalled.get());
        assertEquals(WhatsAppCloneLauncher.REASON_PROFILE_RESTRICTED, hiddenProfile.failureReason);
        assertTrue(events1.contains(WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED));

        // SecurityException from LauncherApps.startMainActivity must also report profile restriction immediately.
        WhatsAppCloneLauncher.ProfileTarget clone = new WhatsAppCloneLauncher.ProfileTarget(
            "com.whatsapp", "com.whatsapp.Main", 10L, false, "WhatsApp Clone", "clone_u10", null, null);
        AtomicInteger attempts = new AtomicInteger();
        List<String> events2 = new ArrayList<>();
        WhatsAppCloneLauncher.LaunchOutcome secBlocked = WhatsAppCloneLauncher.discoverAndLaunch(
            55, 3, 1000L, 100L,
            () -> new WhatsAppCloneLauncher.DiscoveryReport(Collections.singletonList(clone), 2, false, ""),
            t -> {
                attempts.incrementAndGet();
                throw new SecurityException("Not allowed to launch across users");
            },
            fixedFg("com.jarvis.ai", false),
            ms -> {},
            (e, d) -> events2.add(e)
        );
        assertFalse(secBlocked.foregroundVerified);
        assertTrue(secBlocked.profileRestricted);
        assertEquals(1, attempts.get()); // Must NOT retry-loop on SecurityException.
        assertEquals(WhatsAppCloneLauncher.REASON_PROFILE_RESTRICTED, secBlocked.failureReason);
        assertTrue(events2.contains(WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED));
    }

    @Test
    public void launchRetriesExhaustCleanlyWhenWhatsAppStaysInBackground() throws Exception {
        WhatsAppCloneLauncher.ProfileTarget clone = new WhatsAppCloneLauncher.ProfileTarget(
            "com.whatsapp", "com.whatsapp.Main", 10L, false, "WhatsApp Clone", "clone_u10", null, null);
        AtomicInteger attempts = new AtomicInteger();
        List<String> events = new ArrayList<>();

        WhatsAppCloneLauncher.LaunchOutcome out = WhatsAppCloneLauncher.discoverAndLaunch(
            55, 2, 200L, 100L,
            () -> new WhatsAppCloneLauncher.DiscoveryReport(Collections.singletonList(clone), 2, false, ""),
            t -> { attempts.incrementAndGet(); return WhatsAppCloneLauncher.StartResult.ok("sent"); },
            fixedFg("com.jarvis.ai", false),
            ms -> {},
            (e, d) -> events.add(e)
        );

        assertFalse(out.foregroundVerified);
        assertTrue(out.launchAttempted);
        assertFalse(out.profileRestricted);
        assertEquals(2, attempts.get());
        assertEquals(2, out.retryCount);
        assertEquals(WhatsAppCloneLauncher.REASON_STAYED_BACKGROUND, out.failureReason);
        assertEquals("com.jarvis.ai", out.actualForegroundPackage);
        assertTrue(events.contains(WhatsAppCloneLauncher.EVENT_LAUNCH_FAILED));
    }

    @Test
    public void wrongConversationRejectionDuplicatePreventionAndProfileRestrictionPropagation() throws Exception {
        // Wrong WhatsApp chats must be rejected.
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Mom"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Family Group"));
        assertFalse(WhatsAppCloneAccessProbe.isMetaLabel("Ask Meta AI"));
        assertTrue(WhatsAppCloneAccessProbe.isMetaLabel("Meta AI, verified account"));
        assertTrue(WhatsAppCloneAccessProbe.isVerifiedLabel("Verified account"));

        // Duplicate prompt prevention & personal-chat block.
        assertTrue(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, true));
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, false, false)); // already attempted
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            false, true, true, true, true, false, true, true)); // already visible
        assertFalse(WhatsAppCloneSceneAssist.shouldAutoSendWithVerifiedTarget(
            true, true, false, true, true, false, false, true)); // unverified badge

        // Profile restriction propagates verbatim through MetaAiStepAutomation.
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String projectId = "v1544_profile_restricted";
        seedProjectWithVerifiedImages(repo, projectId, 132, 54, true, true);
        MetaAiStepAutomation automation = new MetaAiStepAutomation(repo, new NoOpDriver(), alwaysValidImageVerifier());
        automation.setCloneAutoLauncher((pid, scene, prompt) -> new MetaAiStepAutomation.CloneAutoLaunchResult(
            false,
            WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED,
            "PROFILE_RESTRICTED",
            WhatsAppCloneLauncher.REASON_PROFILE_RESTRICTED,
            "Android 16 cross-profile restriction blocked clone launch.",
            "", "", "",
            WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED,
            "", "com.jarvis.ai", 0, 54, false, false, true, false, false,
            WhatsAppCloneLauncher.EVENT_DISCOVERY_STARTED + " > " + WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED
        ));
        StepOutcome out = automation.execute(projectId, 1, null);
        assertEquals(StepOutcome.Type.WAITING_USER, out.type);
        assertEquals(WhatsAppCloneLauncher.REASON_PROFILE_RESTRICTED, out.waitingReason);
    }

    @Test
    public void modeSwitchPreservesAll54VerifiedImagesAndCompletesToSample4At132Of132() throws Exception {
        ProjectRepository repo = new ProjectRepository(temp.getRoot());
        String projectId = "v1544_switch_and_complete";
        seedProjectWithVerifiedImages(repo, projectId, 132, 54, true, true);
        ArtifactVerifier verifier = alwaysValidImageVerifier();

        // Simulate switching Clone -> Native Meta AI while preserving 54 verified images & Scene 55 checkpoint.
        assertTrue(repo.updateWorkflowArtifacts(projectId, a -> {
            a.remove(MetaAiSourcePolicy.SOURCE_KEY);
            a.remove(MetaAiSourcePolicy.MODE_KEY);
            a.remove("whatsappCloneAutoConfirmedOfficialChat");
            a.remove("whatsappCloneAutoSendScene");
            a.remove("whatsappCloneAutoSendMethod");
        }));
        JSONObject nativeArts = repo.loadWorkflowArtifacts(projectId);
        assertFalse(MetaAiSourcePolicy.isClone(nativeArts));
        assertEquals(54, nativeArts.getJSONArray("generatedImages").length());
        assertEquals(54, nativeArts.getInt("metaAiNextPromptIndex"));
        assertEquals(132, nativeArts.getJSONArray("chatgptImagePrompts").length());

        // Switch back to Clone Auto preserving 54 verified images & Scene 55.
        assertTrue(repo.updateWorkflowArtifacts(projectId, a -> {
            try {
                a.put(MetaAiSourcePolicy.SOURCE_KEY, MetaAiSourcePolicy.WHATSAPP_CLONE);
                a.put(MetaAiSourcePolicy.MODE_KEY, MetaAiSourcePolicy.MODE_AUTO);
                a.put("whatsappCloneAutoConfirmedOfficialChat", true);
                a.remove("metaAiSendAttempt");
                a.remove("metaAiPendingPromptIndex");
                a.remove("metaAiPendingPromptText");
            } catch (Exception ignored) {}
        }));
        MetaAiStepAutomation.ClonePrompt next = MetaAiStepAutomation.prepareClonePrompt(repo, verifier, projectId);
        assertTrue(next.ok());
        assertEquals(55, next.scene);
        assertEquals(132, next.total);

        // Simulate completing all 132/132 images -> Step 6 completes cleanly to JARVIS Sample 4 animation!
        seedProjectWithVerifiedImages(repo, projectId, 132, 132, true, true);
        MetaAiStepAutomation automation = new MetaAiStepAutomation(repo, new NoOpDriver(), verifier);
        AtomicReference<LiveDiagnostics> diagRef = new AtomicReference<>();
        StepOutcome completed = automation.execute(projectId, 0, diagRef::set);
        assertEquals(StepOutcome.Type.COMPLETED, completed.type);
        assertNotNull(diagRef.get());
        assertEquals(132, diagRef.get().verifiedImageCount);
        assertTrue(diagRef.get().nextAction.contains("Sample 4"));
        assertFalse(diagRef.get().nextAction.toLowerCase().contains("google flow"));
    }

    @Test
    public void verifiesAll14MandatoryEventsVersion1544EngineV1028AndCiGate() throws Exception {
        List<String> mandatory = Arrays.asList(
            WhatsAppCloneLauncher.EVENT_DISCOVERY_STARTED,
            WhatsAppCloneLauncher.EVENT_TARGET_VERIFIED,
            WhatsAppCloneLauncher.EVENT_LAUNCH_ATTEMPTED,
            WhatsAppCloneLauncher.EVENT_LAUNCH_FAILED,
            WhatsAppCloneLauncher.EVENT_FOREGROUND_VERIFIED,
            WhatsAppCloneLauncher.EVENT_PROFILE_RESTRICTED,
            WhatsAppCloneLauncher.EVENT_META_AI_CHAT_VERIFIED,
            WhatsAppCloneLauncher.EVENT_PROMPT_VERIFIED,
            WhatsAppCloneLauncher.EVENT_SEND_CONFIRMED,
            WhatsAppCloneLauncher.EVENT_IMAGE_GENERATED,
            WhatsAppCloneLauncher.EVENT_IMAGE_SAVED,
            WhatsAppCloneLauncher.EVENT_IMAGE_VERIFIED,
            WhatsAppCloneLauncher.EVENT_NEXT_SCENE_STARTED,
            WhatsAppCloneLauncher.EVENT_STALE_AUTO_STATE_RECOVERED
        );
        assertEquals(14, mandatory.size());
        for (String ev : mandatory) {
            assertNotNull(ev);
            assertFalse(ev.isEmpty());
        }

        assertEquals(1544, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1544", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);

        String manifest = new String(Files.readAllBytes(Paths.get("src/main/AndroidManifest.xml")), StandardCharsets.UTF_8);
        assertTrue(manifest.contains("com.whatsapp"));
        assertTrue(manifest.contains("com.whatsapp.w4b"));

        String yml = new String(Files.readAllBytes(Paths.get("../.github/workflows/android.yml")), StandardCharsets.UTF_8);
        assertTrue(yml.contains("WhatsAppCloneV1544LaunchAndContinuationTest"));
        assertTrue(yml.contains("1544"));

        String gradle = new String(Files.readAllBytes(Paths.get("build.gradle")), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1544')"));
    }

    private static WhatsAppCloneLauncher.ForegroundProbe fixedFg(String pkg, boolean waWindow) {
        return new WhatsAppCloneLauncher.ForegroundProbe() {
            @Override public String foregroundPackage() { return pkg; }
            @Override public boolean hasActiveWhatsAppWindow() { return waWindow; }
            @Override public String windowInfo() { return "pkg=" + pkg; }
        };
    }

    private static JSONArray seedProjectWithVerifiedImages(
        ProjectRepository repo, String projectId, int totalScenes, int verifiedCount,
        boolean cloneMode, boolean cloneAuto
    ) throws Exception {
        repo.saveProject(projectId, "V1544 Moto G96 Scene 55 Project",
            "Original Hindi voice-over script preserved.", "voice.mp3", "audio/mpeg",
            "voice-bytes-v1544".getBytes(StandardCharsets.UTF_8));
        JSONArray prompts = new JSONArray();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= totalScenes; i++) {
            prompts.put("Create a clean Sample 4 text-free editorial infographic illustration for scene " + i + ".");
            if (i <= verifiedCount) {
                File f = repo.saveArtifactFromStream(projectId, "images", "scene_" + i + ".png",
                    new ByteArrayInputStream(("v1544-scene-" + i).getBytes(StandardCharsets.UTF_8)));
                images.put(new JSONObject()
                    .put("sceneNumber", i)
                    .put("filePath", f.getAbsolutePath())
                    .put("sha256", ProjectRepository.computeSha256Hex(f)));
            }
        }
        JSONObject artifacts = new JSONObject()
            .put("chatgptImagePrompts", prompts)
            .put("generatedImages", images)
            .put("metaAiNextPromptIndex", verifiedCount);
        if (cloneMode) {
            artifacts.put(MetaAiSourcePolicy.SOURCE_KEY, MetaAiSourcePolicy.WHATSAPP_CLONE);
            artifacts.put(MetaAiSourcePolicy.MODE_KEY, cloneAuto ? MetaAiSourcePolicy.MODE_AUTO : MetaAiSourcePolicy.MODE_MANUAL);
            if (cloneAuto) artifacts.put("whatsappCloneAutoConfirmedOfficialChat", true);
        }
        assertTrue(repo.saveWorkflowArtifacts(projectId, artifacts));
        return prompts;
    }

    private static ArtifactVerifier alwaysValidImageVerifier() {
        return new ArtifactVerifier(new ArtifactVerifier.MediaProbe() {
            @Override public ArtifactVerifier.ImageProbeResult inspectImage(File file) {
                return new ArtifactVerifier.ImageProbeResult(true, 1920, 1080, "image/png", "ok");
            }
            @Override public ArtifactVerifier.VideoProbeResult inspectVideo(File file) {
                return new ArtifactVerifier.VideoProbeResult(false, false, false, 0, 0, 0, "", "unused");
            }
        });
    }

    private static final class NoOpDriver implements AutomationDriver {
        @Override public boolean isAccessibilityRegistered() { return false; }
        @Override public boolean isAccessibilityConnected() { return false; }
        @Override public boolean launchApp(String targetAlias) { return false; }
        @Override public boolean launchUrl(String url, String targetAlias) { return false; }
        @Override public String getVerifiedPackage(String targetAlias) { return ""; }
        @Override public ActionOutcome waitForForeground(String t, long ms) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome inspectScreen(String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome setText(String v, String c, String tx, String in, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome click(String v, String c, String tx, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome scroll(String d, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome swipe(String d, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome goBack(String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome tapAt(float x, float y, String t) { return ActionOutcome.error("NA", "", ""); }
        @Override public ActionOutcome captureVisibleResponse(String t) { return ActionOutcome.error("NA", "", ""); }
    }
}
