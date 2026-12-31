package com.jarvis.ai;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/**
 * JARVIS V1550 regression tests enforcing strict WhatsApp Clone Meta AI image save ordering:
 *
 * IMAGE TAP -> DOWNLOAD -> SAVE -> VERIFY -> NEXT PROMPT
 *
 * Proves that filling or sending Scene N+1 is strictly blocked until Scene N's image file
 * exists, is non-empty, has a valid 64-hex SHA-256, and matches the verified image count.
 */
public class WhatsAppCloneV1550StrictSaveSequenceTest {

    private static final String VALID_SHA_54 =
        "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";
    private static final String VALID_SHA_55 =
        "fedcba9876543210fedcba9876543210fedcba9876543210fedcba9876543210";

    private static final String SCENE_54_PROMPT =
        "A cinematic ultra-detailed wide shot of an ancient Himalayan stone monastery glowing softly at golden sunrise with prayer flags fluttering in crisp mountain wind and misty peaks behind.";
    private static final String SCENE_55_PROMPT =
        "A dramatic cinematic wide shot of a young Indian scholar inspecting a carved bronze astrolabe inside a sunlit courtyard filled with warm dust motes, ancient sandstone arches, and lush vines.";
    private static final String SCENE_56_PROMPT =
        "A photorealistic cinematic wide shot of a candlelit observatory library at twilight with star charts spread across a dark teak desk, brass telescope pointing through an arched window at the moon.";

    private static JSONObject buildProjectWith54VerifiedAnd132Prompts() throws Exception {
        JSONObject artifacts = new JSONObject();
        JSONArray images = new JSONArray();
        for (int i = 1; i <= 54; i++) {
            JSONObject img = new JSONObject();
            img.put("sceneNumber", i);
            img.put("filePath", "/storage/emulated/0/JARVIS/images/scene_" + i + ".jpg");
            img.put("sha256", VALID_SHA_54);
            images.put(img);
        }
        JSONArray imagePrompts = new JSONArray();
        JSONArray animationPrompts = new JSONArray();
        for (int i = 1; i <= 132; i++) {
            if (i == 54) {
                imagePrompts.put(SCENE_54_PROMPT);
            } else if (i == 55) {
                imagePrompts.put(SCENE_55_PROMPT);
            } else if (i == 56) {
                imagePrompts.put(SCENE_56_PROMPT);
            } else {
                imagePrompts.put("Scene " + i + " cinematic landscape prompt with unique framing and lighting.");
            }
            animationPrompts.put("Scene " + i + " slow cinematic dolly pan with subtle parallax.");
        }
        artifacts.put("generatedImages", images);
        artifacts.put("imagePrompts", imagePrompts);
        artifacts.put("animationPrompts", animationPrompts);
        artifacts.put("currentScene", 55);
        artifacts.put(WhatsAppCloneImageRecovery.KEY_SCENE_CHECKPOINT, MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED);
        artifacts.put(WhatsAppCloneImageRecovery.KEY_SUBMITTED_SCENE, 55);
        return artifacts;
    }

    @Test
    public void strictGateBlocksFillingOrSendingNextSceneUntilPreviousImageSavedAndSha256Verified() {
        // Scene 56 cannot start when only 54 images are verified (Scene 55 still missing).
        WhatsAppCloneImageRecovery.FillSendDecision countMismatch =
            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(56, 54, true, true, false, false);
        assertFalse(countMismatch.allowed);
        assertEquals(WhatsAppCloneImageRecovery.REASON_PREVIOUS_IMAGE_NOT_VERIFIED, countMismatch.reason);

        // Scene 56 cannot start if Scene 55 file is missing on disk even if count claims 55.
        WhatsAppCloneImageRecovery.FillSendDecision missingFile =
            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(56, 55, false, true, false, false);
        assertFalse(missingFile.allowed);
        assertEquals(WhatsAppCloneImageRecovery.REASON_IMAGE_FILE_OR_SHA256_INVALID, missingFile.reason);

        // Scene 56 cannot start if Scene 55 SHA-256 is invalid or empty.
        WhatsAppCloneImageRecovery.FillSendDecision badSha =
            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(56, 55, true, false, false, false);
        assertFalse(badSha.allowed);
        assertEquals(WhatsAppCloneImageRecovery.REASON_IMAGE_FILE_OR_SHA256_INVALID, badSha.reason);

        // Scene 56 is allowed ONLY once verifiedCount == 55, disk file OK, SHA-256 valid,
        // Scene 56 not yet attempted/submitted, and composer does not hold Scene 57.
        WhatsAppCloneImageRecovery.FillSendDecision allowed =
            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(56, 55, true, true, false, false);
        assertTrue(allowed.allowed);
        assertEquals("", allowed.reason);

        // Invalid scene number is rejected.
        WhatsAppCloneImageRecovery.FillSendDecision invalidScene =
            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(0, 0, false, false, false, false);
        assertFalse(invalidScene.allowed);
        assertEquals(WhatsAppCloneImageRecovery.REASON_PREVIOUS_IMAGE_NOT_VERIFIED, invalidScene.reason);
    }

    @Test
    public void persistedAttemptOrActiveCheckpointLocksOutResendAndTriggersRecovery() throws Exception {
        JSONObject submittedOnly = new JSONObject();
        submittedOnly.put(WhatsAppCloneImageRecovery.KEY_SUBMITTED_SCENE, 55);
        submittedOnly.put(WhatsAppCloneImageRecovery.KEY_SUBMITTED_PROMPT_HASH, "abc123");
        assertTrue(WhatsAppCloneImageRecovery.hasPersistedAttemptOrSubmissionForScene(submittedOnly, 55, "abc123"));
        assertFalse(WhatsAppCloneImageRecovery.hasPersistedAttemptOrSubmissionForScene(submittedOnly, 55, "different"));

        // Persisted single-attempt lock (whatsappCloneAutoSendScene == 55) MUST block fill/resend.
        JSONObject attemptedLock = new JSONObject();
        attemptedLock.put(WhatsAppCloneImageRecovery.KEY_ATTEMPT_SCENE, 55);
        assertTrue(WhatsAppCloneImageRecovery.hasPersistedAttemptOrSubmissionForScene(attemptedLock, 55, "any_hash"));

        // Active recovery checkpoints must block fill/resend.
        String[] activeCheckpoints = {
            MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED,
            MetaAiStepAutomation.CHECKPOINT_IMAGE_GENERATING,
            MetaAiStepAutomation.CHECKPOINT_IMAGE_READY,
            MetaAiStepAutomation.CHECKPOINT_DOWNLOAD_PENDING,
            MetaAiStepAutomation.CHECKPOINT_IMAGE_DOWNLOADED
        };
        for (String ckpt : activeCheckpoints) {
            JSONObject obj = new JSONObject();
            obj.put(WhatsAppCloneImageRecovery.KEY_SCENE_CHECKPOINT, ckpt);
            obj.put(WhatsAppCloneImageRecovery.KEY_SUBMITTED_SCENE, 55);
            assertTrue("Checkpoint must lock scene 55: " + ckpt,
                WhatsAppCloneImageRecovery.hasPersistedAttemptOrSubmissionForScene(obj, 55, "any_hash"));
        }

        // Strict gate blocks fill/send when current scene already submitted or attempted.
        WhatsAppCloneImageRecovery.FillSendDecision decision =
            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(55, 54, true, true, true, false);
        assertFalse(decision.allowed);
        assertEquals(WhatsAppCloneImageRecovery.REASON_CURRENT_SCENE_ALREADY_SUBMITTED, decision.reason);
    }

    @Test
    public void nextPromptAlreadyInComposerBlocksSendAndRoutesToCurrentSceneRecovery() {
        // Exact next scene prompt sitting in composer while Scene 55 is still unverified.
        assertTrue(WhatsAppCloneImageRecovery.isComposerHoldingNextScenePrompt(
            SCENE_56_PROMPT, SCENE_55_PROMPT, SCENE_56_PROMPT));

        // Partial prefix (>= 48 chars) of next scene prompt in composer also triggers block.
        String partialNext = SCENE_56_PROMPT.substring(0, 64);
        assertTrue(WhatsAppCloneImageRecovery.isComposerHoldingNextScenePrompt(
            partialNext, SCENE_55_PROMPT, SCENE_56_PROMPT));

        // Current scene prompt in composer is NOT misclassified as next scene prompt.
        assertFalse(WhatsAppCloneImageRecovery.isComposerHoldingNextScenePrompt(
            SCENE_55_PROMPT, SCENE_55_PROMPT, SCENE_56_PROMPT));

        // Empty composer or placeholder text is NOT misclassified as next scene prompt.
        assertFalse(WhatsAppCloneImageRecovery.isComposerHoldingNextScenePrompt(
            "", SCENE_55_PROMPT, SCENE_56_PROMPT));
        assertFalse(WhatsAppCloneImageRecovery.isComposerHoldingNextScenePrompt(
            "Message", SCENE_55_PROMPT, SCENE_56_PROMPT));

        // Gate rejects sending when next prompt is already in composer.
        WhatsAppCloneImageRecovery.FillSendDecision blocked =
            WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(55, 54, true, true, false, true);
        assertFalse(blocked.allowed);
        assertEquals(WhatsAppCloneImageRecovery.REASON_NEXT_PROMPT_BLOCKED_PREV_IMAGE_PENDING, blocked.reason);
    }

    @Test
    public void sceneImageRecordValidationEnforcesFileExistenceNonZeroSizeAndValidSha256() throws Exception {
        assertTrue(WhatsAppCloneImageRecovery.isValidSha256Hex(VALID_SHA_54));
        assertTrue(WhatsAppCloneImageRecovery.isValidSha256Hex(VALID_SHA_55.toUpperCase()));
        assertFalse(WhatsAppCloneImageRecovery.isValidSha256Hex(null));
        assertFalse(WhatsAppCloneImageRecovery.isValidSha256Hex(""));
        assertFalse(WhatsAppCloneImageRecovery.isValidSha256Hex("abc123"));
        assertFalse(WhatsAppCloneImageRecovery.isValidSha256Hex(VALID_SHA_54.substring(0, 63) + "g"));
        assertFalse(WhatsAppCloneImageRecovery.isValidSha256Hex(VALID_SHA_54 + "0"));

        JSONObject artifacts = buildProjectWith54VerifiedAnd132Prompts();

        // Valid existing non-empty file with valid 64-hex SHA-256 passes.
        assertTrue(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 54, true, 128_000L));

        // Missing file or zero-byte file MUST fail verification.
        assertFalse(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 54, false, 128_000L));
        assertFalse(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 54, true, 0L));

        // Unsaved scene 55 fails verification.
        assertFalse(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(artifacts, 55, true, 128_000L));

        // Empty filePath fails verification.
        JSONObject missingPath = buildProjectWith54VerifiedAnd132Prompts();
        missingPath.getJSONArray("generatedImages").getJSONObject(53).put("filePath", "");
        assertFalse(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(missingPath, 54, true, 128_000L));

        // Invalid/truncated SHA-256 fails verification.
        JSONObject badSha = buildProjectWith54VerifiedAnd132Prompts();
        badSha.getJSONArray("generatedImages").getJSONObject(53).put("sha256", "deadbeef");
        assertFalse(WhatsAppCloneImageRecovery.isSceneImageRecordVerified(badSha, 54, true, 128_000L));
    }

    @Test
    public void downloadRetryPolicyRetriesTransientFailuresWithoutDoubleClickingOrRegenerating() {
        assertEquals(3, WhatsAppCloneImageRecovery.MAX_TAP_ATTEMPTS_PER_CARD);
        assertEquals(2, WhatsAppCloneImageRecovery.MAX_DOWNLOAD_RETRIES);

        // Retries transient pre-tap failures up to maxRetries.
        assertTrue(WhatsAppCloneImageRecovery.shouldRetryDownload("", false, 0, 2));
        assertTrue(WhatsAppCloneImageRecovery.shouldRetryDownload("VIEWER_CONTROL_NOT_FOUND", false, 0, 2));
        assertTrue(WhatsAppCloneImageRecovery.shouldRetryDownload("RETRY", false, 1, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldRetryDownload("RETRY", false, 2, 2));

        // NEVER double-clicks Download after a Download tap was already dispatched.
        assertFalse(WhatsAppCloneImageRecovery.shouldRetryDownload("RETRY", true, 0, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldRetryDownload("DOWNLOAD_TAPPED", false, 0, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldRetryDownload("IMPORT_REQUIRED", false, 0, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldRetryDownload("VERIFIED", false, 0, 2));
        assertFalse(WhatsAppCloneImageRecovery.shouldRetryDownload("STOPPED", false, 0, 2));
    }

    @Test
    public void truncatedWhatsAppBubbleMatchesUniquePromptAndRejectsNeighborCollisions() {
        String truncated80 = SCENE_55_PROMPT.substring(0, 80);

        // English "Read more", Hindi "और पढ़ें", and ellipsis truncation match Scene 55 uniquely.
        assertTrue(WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(
            SCENE_55_PROMPT, truncated80 + "... Read more", SCENE_54_PROMPT, SCENE_56_PROMPT));
        assertTrue(WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(
            SCENE_55_PROMPT, truncated80 + "… और पढ़ें", SCENE_54_PROMPT, SCENE_56_PROMPT));
        assertTrue(WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(
            SCENE_55_PROMPT, truncated80 + "…", SCENE_54_PROMPT, SCENE_56_PROMPT));

        // Too-short truncation (< 70 chars) is rejected.
        assertFalse(WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(
            SCENE_55_PROMPT, SCENE_55_PROMPT.substring(0, 50) + "…", SCENE_54_PROMPT, SCENE_56_PROMPT));

        // Shared-prefix collision with neighboring Scene 54 or 56 MUST be rejected.
        String sharedPrefix =
            "A cinematic ultra-detailed wide shot of an ancient sacred temple courtyard illuminated at sunrise with gentle incense ";
        String pPrev = sharedPrefix + "and brass bells hanging from wooden pillars.";
        String pCurr = sharedPrefix + "and a stone fountain surrounded by blooming lotus flowers.";
        String pNext = sharedPrefix + "and crimson silk banners rippling softly above stairs.";
        assertFalse(WhatsAppCloneImageRecovery.isSubmittedPromptWithNeighbors(
            pCurr, sharedPrefix.trim() + "… Read more", pPrev, pNext));
    }

    @Test
    public void preservesExisting132SceneProjectStateAndUpgradesToV1550() throws Exception {
        JSONObject artifacts = buildProjectWith54VerifiedAnd132Prompts();
        assertEquals(54, artifacts.getJSONArray("generatedImages").length());
        assertEquals(132, artifacts.getJSONArray("imagePrompts").length());
        assertEquals(132, artifacts.getJSONArray("animationPrompts").length());
        assertEquals(55, artifacts.getInt("currentScene"));
        assertEquals(MetaAiStepAutomation.CHECKPOINT_PROMPT_SUBMITTED,
            artifacts.getString(WhatsAppCloneImageRecovery.KEY_SCENE_CHECKPOINT));

        // Scene 55 is locked into recovery; Scene 56 cannot start.
        assertTrue(WhatsAppCloneImageRecovery.hasPersistedAttemptOrSubmissionForScene(artifacts, 55, ""));
        assertFalse(WhatsAppCloneImageRecovery.canFillOrSendScenePrompt(56, 54, true, true, false, false).allowed);

        // Version and rendering engine preservation checks.
        assertEquals("V1028", JarvisVersionInfo.ENGINE_VERSION);
        assertEquals(1028, JarvisVersionInfo.ENGINE_CODE);
        assertEquals(1555, JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_CODE);
        assertEquals("1.0.1555", JarvisVersionInfo.DEFAULT_PACKAGE_VERSION_NAME);

        File gradleFile = new File("build.gradle");
        if (!gradleFile.exists()) gradleFile = new File("app/build.gradle");
        String gradle = new String(Files.readAllBytes(gradleFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(gradle.contains("getOrElse('1555')"));

        File ymlFile = new File("../.github/workflows/android.yml");
        if (!ymlFile.exists()) ymlFile = new File(".github/workflows/android.yml");
        String yml = new String(Files.readAllBytes(ymlFile.toPath()), StandardCharsets.UTF_8);
        assertTrue(yml.contains("1555"));
        assertTrue(yml.contains("WhatsAppCloneV1550StrictSaveSequenceTest"));
        assertTrue(yml.contains("JARVIS_EXPECTED_DEBUG_SIGNER_SHA256"));
        assertTrue(yml.contains("RESTORED_KEY_SHA256"));
    }
    @Test
    public void currentCollapsedPromptAtTopEdgeIsNotDiscardedAsHeader() {
        // Screenshot: 1080x2400; header identity scan ends at 432; real title ends at 190;
        // current outgoing prompt starts at 248, bottom 1144, ready artwork starts at 1261.
        String intro = "Create a professional text-free editorial infographic illustration in 16:9 landscape, 4K resolution, on an absolutely pure flat white background. ";
        String p83 = intro + "Illustrate the clear speaker communicating with an attentive partner.";
        String p84 = intro + "Illustrate the learner attempting to recall verbal advice heard earlier while seated at a compact study desk. Show a thoughtful expression and a closed notebook.";
        String p85 = intro + "Illustrate a different learner remembering a practical demonstration.";
        String prefix = p84.substring(0, p84.indexOf("Show")).trim();
        String collapsed = prefix.replace("pure flat", "pure\u00a0flat") + "… Read\nmore";
        assertTrue(WhatsAppCloneImageRecovery.isTopEdgePromptAnchor(
            248, 1144, 432, 190, p84, collapsed, p83, p85));
        assertTrue(WhatsAppCloneImageRecovery.isTopEdgePromptAnchor(
            248, 1144, 432, 190, p84, prefix + "…", p83, p85));
        assertFalse("Common template must not identify the wrong scene",
            WhatsAppCloneImageRecovery.isTopEdgePromptAnchor(
                248, 1144, 432, 190, p84, intro.trim() + "… Read more", p83, p85));
        assertFalse(WhatsAppCloneImageRecovery.isTopEdgePromptAnchor(
            248, 1144, 432, 190, p84, p83, p83, p85));
        assertFalse("Header content cannot become an anchor",
            WhatsAppCloneImageRecovery.isTopEdgePromptAnchor(
                132, 380, 432, 190, p84, collapsed, p83, p85));
        assertFalse("Unrelated response must not count as submitted prompt",
            WhatsAppCloneImageRecovery.isTopEdgePromptAnchor(
                248, 1144, 432, 190, p84, "Ho gaya — Single cell, text-free, 16:9 ready hai:", p83, p85));
    }

}
