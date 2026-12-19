package com.jarvis.ai;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import org.json.JSONObject;
import org.json.JSONException;

/**
 * Private, Flow-automation-only readback: never serialize actual editable text.
 * Hash complete text before preview sanitizing/truncating; preserve exact and whitespace-normalized checks.
 */
final class FlowPromptReadback {
    final int length;
    final String exactSha256;
    final String normalizedSha256;

    private FlowPromptReadback(int length, String exactSha256, String normalizedSha256) {
        this.length = length;
        this.exactSha256 = exactSha256;
        this.normalizedSha256 = normalizedSha256;
    }

    static FlowPromptReadback capture(CharSequence text, CharSequence hint, boolean showingHint) {
        String actual = text == null ? "" : text.toString();
        if (showingHint || UiCheckHelper.isFlowPromptPlaceholderText(actual, hint == null ? "" : hint.toString())) {
            actual = "";
        }
        return new FlowPromptReadback(actual.length(), sha256(actual), sha256(normalize(actual)));
    }

    void writeTo(JSONObject item) throws JSONException {
        item.put("flowPromptLength", length);
        item.put("flowPromptExactSha256", exactSha256);
        item.put("flowPromptNormalizedSha256", normalizedSha256);
    }

    static FlowPromptReadback fromJson(JSONObject item) {
        if (!item.has("flowPromptLength")) return null;
        int length = item.optInt("flowPromptLength", -1);
        String exact = item.optString("flowPromptExactSha256", "");
        String normalized = item.optString("flowPromptNormalizedSha256", "");
        if (length < 0 || !exact.matches("[0-9a-f]{64}") || !normalized.matches("[0-9a-f]{64}")) return null;
        return new FlowPromptReadback(length, exact, normalized);
    }

    String verify(String expected) {
        if (expected == null || expected.trim().isEmpty()) return "MISMATCH";
        if (length == 0) return "EMPTY";
        if (expected.length() == length && exactSha256.equals(sha256(expected))) return "VERIFIED_EXACT";
        if (normalizedSha256.equals(sha256(normalize(expected)))) return "VERIFIED_NORMALIZED";
        return "MISMATCH";
    }

    private static String normalize(String text) {
        return text.replace("\r\n", "\n").trim().replaceAll("\\s+", " ");
    }

    private static String sha256(String text) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(64);
            for (byte b : digest) {
                hex.append(Character.forDigit((b & 0xff) >>> 4, 16));
                hex.append(Character.forDigit(b & 0x0f, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
