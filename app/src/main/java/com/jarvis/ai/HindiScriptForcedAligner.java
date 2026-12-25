package com.jarvis.ai;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Pure-Java script-to-ASR forced alignment engine (Version 1016).
 *
 * Aligns recognized Hindi/English speech tokens (with genuine audio start/end timestamps
 * and confidence scores from an on-device ASR model such as Vosk `vosk-model-small-hi-0.22`)
 * monotonically against the EXACT original Hindi script:
 * - Preserves 100% of original Hindi spelling, punctuation, numbers, and mixed English terms.
 * - Never replaces original script words with ASR transcription.
 * - Uses Needleman-Wunsch dynamic programming + Hindi/English transliteration & digit folding.
 * - Marks directly matched tokens as `exactWord=true` and interpolated gaps as `exactWord=false`
 *   (strictly honest reporting — never disguises interpolation as exact word recognition).
 * - Derives scene-level boundaries directly from genuine aligned word spans without cutting speech.
 */
final class HindiScriptForcedAligner {

    static final String METHOD_VOSK_EXACT = "VOSK_HINDI_FORCED_ALIGNMENT";
    static final String METHOD_VOSK_PARTIAL = "VOSK_HINDI_PARTIAL_ALIGNMENT";
    static final String METHOD_ACOUSTIC_FALLBACK = Sample4WordSyncPlan.MODE_ACOUSTIC_PAUSE_ASSISTED;

    static final class RecognizedWord {
        final String word;
        final long startMs;
        final long endMs;
        final double confidence;

        RecognizedWord(String word, long startMs, long endMs, double confidence) {
            this.word = word == null ? "" : word.trim();
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs + 20L, endMs);
            this.confidence = Math.max(0.0, Math.min(1.0, Double.isFinite(confidence) ? confidence : 0.0));
        }
    }

    static final class AlignedWord {
        final String originalWord;
        final long startMs;
        final long endMs;
        final double confidence;
        final boolean exactWord;
        final boolean interpolated;
        final String matchType;

        AlignedWord(String originalWord, long startMs, long endMs, double confidence,
                    boolean exactWord, boolean interpolated) {
            this(originalWord, startMs, endMs, confidence, exactWord, interpolated,
                exactWord ? "EXACT" : (interpolated ? "INTERPOLATED" : "ESTIMATED"));
        }

        AlignedWord(String originalWord, long startMs, long endMs, double confidence,
                    boolean exactWord, boolean interpolated, String matchType) {
            this.originalWord = originalWord;
            this.startMs = Math.max(0L, startMs);
            this.endMs = Math.max(this.startMs + 20L, endMs);
            this.confidence = Math.max(0.0, Math.min(1.0, confidence));
            this.exactWord = exactWord;
            this.interpolated = interpolated;
            this.matchType = matchType == null || matchType.isEmpty()
                ? (exactWord ? "EXACT" : "INTERPOLATED") : matchType;
        }
    }

    static final class SceneAlignment {
        final int sceneNumber;
        final long startMs;
        final long endMs;
        final long speechStartMs;
        final long speechEndMs;
        final int exactWordCount;
        final int totalWordCount;
        final double matchedRatio;
        final double avgConfidence;
        final List<AlignedWord> words;

        SceneAlignment(int sceneNumber, long startMs, long endMs, long speechStartMs, long speechEndMs,
                       int exactWordCount, int totalWordCount, double matchedRatio, double avgConfidence,
                       List<AlignedWord> words) {
            this.sceneNumber = sceneNumber;
            this.startMs = startMs;
            this.endMs = endMs;
            this.speechStartMs = speechStartMs;
            this.speechEndMs = speechEndMs;
            this.exactWordCount = exactWordCount;
            this.totalWordCount = totalWordCount;
            this.matchedRatio = matchedRatio;
            this.avgConfidence = avgConfidence;
            this.words = Collections.unmodifiableList(words);
        }
    }

    static final class FullAlignment {
        final String method;
        final String modelId;
        final double exactWordRatio;
        final double avgConfidence;
        final int exactWordCount;
        final int totalWordCount;
        final int recognizedWordCount;
        final List<SceneAlignment> scenes;
        final Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordSpanMap;

        FullAlignment(String method, String modelId, double exactWordRatio, double avgConfidence,
                      int exactWordCount, int totalWordCount, List<SceneAlignment> scenes,
                      Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordSpanMap) {
            this(method, modelId, exactWordRatio, avgConfidence, exactWordCount, totalWordCount, -1, scenes, wordSpanMap);
        }

        FullAlignment(String method, String modelId, double exactWordRatio, double avgConfidence,
                      int exactWordCount, int totalWordCount, int recognizedWordCount, List<SceneAlignment> scenes,
                      Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> wordSpanMap) {
            this.method = method;
            this.modelId = modelId;
            this.exactWordRatio = exactWordRatio;
            this.avgConfidence = avgConfidence;
            this.exactWordCount = exactWordCount;
            this.totalWordCount = totalWordCount;
            this.recognizedWordCount = recognizedWordCount;
            this.scenes = Collections.unmodifiableList(scenes);
            this.wordSpanMap = Collections.unmodifiableMap(wordSpanMap);
        }
    }

    // Hindi-English mixed vocabulary equivalence map (matching only; NEVER modifies original script).
    private static final Map<String, String> EQUIVALENTS = new HashMap<>();
    static {
        putEq("rupees", "रुपये"); putEq("rupee", "रुपये"); putEq("rs", "रुपये"); putEq("inr", "रुपये");
        putEq("रुपए", "रुपये"); putEq("रुपया", "रुपये");
        putEq("percent", "प्रतिशत"); putEq("percentage", "प्रतिशत"); putEq("फीसदी", "प्रतिशत");
        putEq("lakh", "लाख"); putEq("lakhs", "लाख"); putEq("crore", "करोड़"); putEq("करोड़", "करोड़");
        putEq("thousand", "हजार"); putEq("हज़ार", "हजार"); putEq("हज़ार", "हजार");
        putEq("ro", "आरओ"); putEq("cctv", "सीसीटीवी"); putEq("dvr", "डीवीआर"); putEq("nvr", "एनवीआर");
        putEq("hdd", "हार्डडिस्क"); putEq("water", "वॉटर"); putEq("वाटर", "वॉटर");
        putEq("purifier", "प्यूरिफायर"); putEq("प्यूरीफायर", "प्यूरिफायर");
        putEq("business", "बिजनेस"); putEq("video", "वीडियो"); putEq("mobile", "मोबाइल");
        putEq("phone", "फोन"); putEq("camera", "कैमरा"); putEq("cameras", "कैमरा");
        putEq("customer", "ग्राहक"); putEq("client", "ग्राहक"); putEq("service", "सर्विस");
        putEq("maintenance", "मेंटेनेंस"); putEq("installation", "इंस्टॉलेशन");
        putEq("इंस्टालेशन", "इंस्टॉलेशन"); putEq("school", "स्कूल"); putEq("store", "दुकान");
        putEq("factory", "फैक्ट्री"); putEq("फैक्टरी", "फैक्ट्री"); putEq("profit", "मुनाफा");
        putEq("income", "कमाई"); putEq("investment", "निवेश"); putEq("skill", "स्किल");
        putEq("month", "महीने"); putEq("months", "महीने"); putEq("year", "साल"); putEq("years", "साल");
        putEq("balloon", "बैलून"); putEq("decoration", "सजावट"); putEq("birthday", "बर्थडे");
        putEq("hello", "हेलो"); putEq("दोस्तों", "दोस्त"); putEq("हाँ", "हां");
    }

    private static void putEq(String key, String canonical) {
        EQUIVALENTS.put(key.toLowerCase(Locale.ROOT), canonical);
    }

    private HindiScriptForcedAligner() {}

    /**
     * Normalizes a token strictly for fuzzy ASR matching (original token stays untouched everywhere).
     */
    static String normalizeToken(String raw) {
        if (raw == null) return "";
        String s = Normalizer.normalize(raw, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        // Convert Devanagari digits ०-९ to ASCII 0-9 for numeric matching.
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '₹') {
                sb.append("रुपये");
                continue;
            }
            if (ch == '%') {
                sb.append("प्रतिशत");
                continue;
            }
            if (ch >= '\u0966' && ch <= '\u096F') {
                sb.append((char) ('0' + (ch - '\u0966')));
                continue;
            }
            // Fold chandrabindu/nukta variations common in Hindi ASR output.
            if (ch == '\u0901') {
                sb.append('\u0902');
                continue;
            }
            if (ch == '\u093C') {
                continue;
            }
            int type = Character.getType(ch);
            if (Character.isLetterOrDigit(ch) || type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK) {
                sb.append(ch);
            }
        }
        String folded = sb.toString().trim();
        if (folded.isEmpty()) return "";
        String eq = EQUIVALENTS.get(folded);
        return eq != null ? eq : folded;
    }

    /** Returns similarity score in [0.0, 1.0] between two normalized tokens. */
    static double tokenSimilarity(String rawA, String rawB) {
        String a = normalizeToken(rawA);
        String b = normalizeToken(rawB);
        if (a.isEmpty() || b.isEmpty()) return 0.0;
        if (a.equals(b)) return 1.0;
        // Handle Devanagari stripped-matra consonant skeleton match (e.g., बिजनेस vs बिज़नस).
        String sa = stripMatras(a);
        String sb = stripMatras(b);
        if (!sa.isEmpty() && sa.equals(sb)) return 0.90;
        int dist = levenshtein(a, b);
        int maxLen = Math.max(a.length(), b.length());
        double editSim = 1.0 - (dist / (double) Math.max(1, maxLen));
        if (!sa.isEmpty() && !sb.isEmpty()) {
            int sDist = levenshtein(sa, sb);
            double skelSim = 1.0 - (sDist / (double) Math.max(1, Math.max(sa.length(), sb.length())));
            return Math.max(editSim, skelSim * 0.92);
        }
        return Math.max(0.0, editSim);
    }

    private static String stripMatras(String s) {
        StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int type = Character.getType(c);
            if (type != Character.NON_SPACING_MARK && type != Character.COMBINING_SPACING_MARK) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int levenshtein(String a, String b) {
        int n = a.length(), m = b.length();
        int[] prev = new int[m + 1];
        int[] curr = new int[m + 1];
        for (int j = 0; j <= m; j++) prev[j] = j;
        for (int i = 1; i <= n; i++) {
            curr[0] = i;
            char ca = a.charAt(i - 1);
            for (int j = 1; j <= m; j++) {
                int cost = ca == b.charAt(j - 1) ? 0 : 1;
                curr[j] = Math.min(Math.min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost);
            }
            int[] tmp = prev; prev = curr; curr = tmp;
        }
        return prev[m];
    }

    /** Splits a scene script into display-preserving whitespace tokens (keeps punctuation & digits intact). */
    static List<String> tokenizeOriginal(String script) {
        String norm = LocalFinalEditPlan.normalize(script);
        if (norm.isEmpty()) return Collections.emptyList();
        List<String> out = new ArrayList<>();
        for (String w : norm.split(" ")) {
            if (!w.trim().isEmpty()) out.add(w.trim());
        }
        return out;
    }

    static String stripEdgePunctuation(String token) {
        if (token == null) return "";
        return token.replaceAll("^[\\p{P}\\s\"'“”‘’()\\[\\]{}]+|[\\p{P}\\s\"'“”‘’।,?!…—–:;()\\[\\]{}]+$", "");
    }

    /**
     * Aligns ordered original scene scripts against recognized ASR word timestamps using bounded
     * monotonic dynamic programming (banded for 10/15/20-minute videos so memory stays tiny).
     */
    static FullAlignment alignScripts(
        List<Integer> sceneNumbers,
        List<String> sceneScripts,
        List<RecognizedWord> asrWords,
        long audioDurationMs,
        Sample4NarrationClock clock,
        String modelId
    ) {
        if (sceneScripts == null || sceneScripts.isEmpty() || sceneNumbers == null
            || sceneNumbers.size() != sceneScripts.size()) {
            throw new IllegalArgumentException("Invalid scenes for forced alignment");
        }
        if (asrWords == null || asrWords.isEmpty()) {
            return new FullAlignment(METHOD_ACOUSTIC_FALLBACK, modelId == null ? "" : modelId,
                0.0, 0.0, 0, 0, Collections.emptyList(), Collections.emptyMap());
        }

        // Flatten original script words while keeping exact scene ownership.
        List<String> flatOrig = new ArrayList<>();
        int[] sceneStartIdx = new int[sceneScripts.size()];
        int[] sceneWordCount = new int[sceneScripts.size()];
        for (int s = 0; s < sceneScripts.size(); s++) {
            sceneStartIdx[s] = flatOrig.size();
            List<String> tokens = tokenizeOriginal(sceneScripts.get(s));
            flatOrig.addAll(tokens);
            sceneWordCount[s] = tokens.size();
        }
        int n = flatOrig.size();
        int m = asrWords.size();
        int[] matchAsr = new int[n];
        for (int i = 0; i < n; i++) matchAsr[i] = -1;

        // Banded Needleman-Wunsch dynamic programming for O(n * band) memory & speed.
        // Supports 133-scene / 20-minute scripts (~3000 words) cleanly under a few MB RAM.
        int band = Math.max(48, Math.min(220, Math.abs(n - m) + 48));
        final double GAP_PENALTY = -0.35;
        final double MATCH_THRESHOLD = 0.58;

        // Precompute normalized tokens once.
        String[] origNorm = new String[n];
        String[] asrNorm = new String[m];
        for (int i = 0; i < n; i++) origNorm[i] = normalizeToken(flatOrig.get(i));
        for (int j = 0; j < m; j++) asrNorm[j] = normalizeToken(asrWords.get(j).word);

        // Sparse banded DP storage: store backpointers (0=diag, 1=up, 2=left) inside band window.
        int[] rowLo = new int[n + 1];
        byte[][] trace = new byte[n + 1][];
        double[] prevScore = null;
        for (int i = 0; i <= n; i++) {
            int center = (int) Math.round((i * (double) m) / Math.max(1, n));
            int lo = Math.max(0, center - band);
            int hi = Math.min(m, center + band);
            rowLo[i] = lo;
            int width = hi - lo + 1;
            double[] currScore = new double[width];
            byte[] currTrace = new byte[width];
            for (int idx = 0; idx < width; idx++) {
                int j = lo + idx;
                if (i == 0 && j == 0) {
                    currScore[idx] = 0.0;
                    currTrace[idx] = 0;
                    continue;
                }
                double best = Double.NEGATIVE_INFINITY;
                byte dir = 1;
                // Diagonal (match / mismatch)
                if (i > 0 && j > 0) {
                    int pIdx = (j - 1) - rowLo[i - 1];
                    if (pIdx >= 0 && pIdx < prevScore.length) {
                        double sim = origNorm[i - 1].isEmpty() || asrNorm[j - 1].isEmpty()
                            ? 0.0 : tokenSimilarity(origNorm[i - 1], asrNorm[j - 1]);
                        double diagScore = prevScore[pIdx] + (sim >= MATCH_THRESHOLD ? (sim * 1.45) : -0.45);
                        if (diagScore > best) {
                            best = diagScore;
                            dir = 0;
                        }
                    }
                }
                // Up (skip original word)
                if (i > 0) {
                    int pIdx = j - rowLo[i - 1];
                    if (pIdx >= 0 && pIdx < prevScore.length) {
                        double upScore = prevScore[pIdx] + GAP_PENALTY;
                        if (upScore > best) {
                            best = upScore;
                            dir = 1;
                        }
                    }
                }
                // Left (skip extra ASR token)
                if (j > 0 && idx > 0) {
                    double leftScore = currScore[idx - 1] + GAP_PENALTY;
                    if (leftScore > best) {
                        best = leftScore;
                        dir = 2;
                    }
                }
                currScore[idx] = best;
                currTrace[idx] = dir;
            }
            trace[i] = currTrace;
            prevScore = currScore;
        }

        // Backtrack from (n, m) to (0, 0).
        int ci = n, cj = m;
        while (ci > 0 || cj > 0) {
            int idx = cj - rowLo[ci];
            if (idx < 0 || idx >= trace[ci].length) break;
            byte dir = trace[ci][idx];
            if (dir == 0 && ci > 0 && cj > 0) {
                double sim = tokenSimilarity(origNorm[ci - 1], asrNorm[cj - 1]);
                if (sim >= MATCH_THRESHOLD) {
                    matchAsr[ci - 1] = cj - 1;
                }
                ci--;
                cj--;
            } else if (dir == 1 && ci > 0) {
                ci--;
            } else if (cj > 0) {
                cj--;
            } else {
                break;
            }
        }

        // Build per-word aligned timestamps; unmatched words are interpolated honestly (exactWord=false).
        long safeAudioEnd = Math.max(audioDurationMs, asrWords.get(m - 1).endMs);
        AlignedWord[] alignedAll = new AlignedWord[n];
        int exactCount = 0;
        double confSum = 0.0;

        for (int i = 0; i < n; i++) {
            int mj = matchAsr[i];
            if (mj >= 0) {
                RecognizedWord rw = asrWords.get(mj);
                String rawOrig = stripEdgePunctuation(flatOrig.get(i));
                String rawAsr = stripEdgePunctuation(rw.word);
                String mType;
                if (!rawOrig.isEmpty() && rawOrig.equalsIgnoreCase(rawAsr)) {
                    mType = "EXACT";
                } else if (!origNorm[i].isEmpty() && origNorm[i].equals(asrNorm[mj])) {
                    mType = "NORMALIZED";
                } else {
                    mType = "FUZZY";
                }
                alignedAll[i] = new AlignedWord(flatOrig.get(i), rw.startMs, rw.endMs, rw.confidence, true, false, mType);
                exactCount++;
                confSum += rw.confidence;
            }
        }
        // Monotonically interpolate gaps between genuine anchor timestamps (clearly marked interpolated=true).
        for (int i = 0; i < n; ) {
            if (alignedAll[i] != null) {
                i++;
                continue;
            }
            int gStart = i;
            while (i < n && alignedAll[i] == null) i++;
            int gEnd = i; // exclusive
            long leftMs = (gStart > 0 && alignedAll[gStart - 1] != null) ? alignedAll[gStart - 1].endMs : 0L;
            long rightMs = (gEnd < n && alignedAll[gEnd] != null) ? alignedAll[gEnd].startMs : safeAudioEnd;
            if (rightMs <= leftMs) rightMs = leftMs + (gEnd - gStart) * 80L;
            int gapCount = gEnd - gStart;
            for (int k = 0; k < gapCount; k++) {
                long ws = leftMs + ((rightMs - leftMs) * k) / gapCount;
                long we = leftMs + ((rightMs - leftMs) * (k + 1)) / gapCount;
                if (we <= ws) we = ws + 20L;
                alignedAll[gStart + k] = new AlignedWord(flatOrig.get(gStart + k), ws, we, 0.0, false, true, "INTERPOLATED");
            }
        }

        // Convert flat word alignment into scene-level boundaries (snapping seams to natural silence when present).
        int scCount = sceneScripts.size();
        List<SceneAlignment> sceneAlignments = new ArrayList<>(scCount);
        Map<Integer, Map<String, Sample4WordSyncPlan.AlignedSpan>> spanMap = new LinkedHashMap<>();

        long[] rawSpeechStarts = new long[scCount];
        long[] rawSpeechEnds = new long[scCount];
        for (int s = 0; s < scCount; s++) {
            int a = sceneStartIdx[s];
            int count = sceneWordCount[s];
            if (count <= 0) {
                rawSpeechStarts[s] = s == 0 ? 0L : rawSpeechEnds[s - 1];
                rawSpeechEnds[s] = rawSpeechStarts[s] + 250L;
            } else {
                rawSpeechStarts[s] = alignedAll[a].startMs;
                rawSpeechEnds[s] = Math.max(rawSpeechStarts[s] + 40L, alignedAll[a + count - 1].endMs);
            }
        }

        long runningBoundary = 0L;
        for (int s = 0; s < scCount; s++) {
            int sceneNum = sceneNumbers.get(s);
            int a = sceneStartIdx[s];
            int count = sceneWordCount[s];
            long speechStart = rawSpeechStarts[s];
            long speechEnd = rawSpeechEnds[s];
            long endBoundary;
            if (s == scCount - 1) {
                endBoundary = Math.max(safeAudioEnd, Math.max(runningBoundary + 250L, speechEnd));
            } else {
                long nextSpeechStart = rawSpeechStarts[s + 1];
                long midpoint = (speechEnd + Math.max(speechEnd, nextSpeechStart)) / 2L;
                long lo = Math.max(runningBoundary + 250L, Math.min(midpoint, speechEnd));
                long hi = Math.max(lo, Math.max(midpoint, nextSpeechStart));
                if (clock != null && clock.usable() && hi > lo) {
                    // Use adjacent natural silence between genuine aligned phrases without cutting speech.
                    endBoundary = clock.sceneBoundary(midpoint, lo, Math.min(safeAudioEnd - 250L, hi));
                } else {
                    endBoundary = Math.max(lo, Math.min(safeAudioEnd - 250L * (scCount - 1 - s), midpoint));
                }
            }
            if (endBoundary <= runningBoundary) endBoundary = runningBoundary + 250L;

            List<AlignedWord> scWords = new ArrayList<>(count);
            Map<String, Sample4WordSyncPlan.AlignedSpan> wordLookup = new LinkedHashMap<>();
            int scExact = 0;
            double scConfSum = 0.0;
            for (int k = 0; k < count; k++) {
                AlignedWord aw = alignedAll[a + k];
                scWords.add(aw);
                if (aw.exactWord) {
                    scExact++;
                    scConfSum += aw.confidence;
                }
                // Register exact display word, punctuation-stripped key, and normalized token key.
                Sample4WordSyncPlan.AlignedSpan span = new Sample4WordSyncPlan.AlignedSpan(
                    aw.startMs, aw.endMs, aw.exactWord, aw.confidence, aw.interpolated, aw.matchType);
                wordLookup.putIfAbsent(aw.originalWord, span);
                String stripped = stripEdgePunctuation(aw.originalWord);
                if (!stripped.isEmpty()) wordLookup.putIfAbsent(stripped, span);
                String norm = normalizeToken(aw.originalWord);
                if (!norm.isEmpty()) wordLookup.putIfAbsent(norm, span);
            }
            double scRatio = count == 0 ? 0.0 : scExact / (double) count;
            double scAvgConf = scExact == 0 ? 0.0 : scConfSum / scExact;
            sceneAlignments.add(new SceneAlignment(sceneNum, runningBoundary, endBoundary, speechStart, speechEnd,
                scExact, count, scRatio, scAvgConf, scWords));
            if (!wordLookup.isEmpty()) {
                spanMap.put(sceneNum, Collections.unmodifiableMap(wordLookup));
            }
            runningBoundary = endBoundary;
        }

        double globalRatio = n == 0 ? 0.0 : exactCount / (double) n;
        double globalConf = exactCount == 0 ? 0.0 : confSum / exactCount;
        String method;
        if (globalRatio >= 0.70) {
            method = METHOD_VOSK_EXACT;
        } else if (globalRatio >= 0.20) {
            method = METHOD_VOSK_PARTIAL;
        } else {
            method = METHOD_ACOUSTIC_FALLBACK;
        }
        return new FullAlignment(method, modelId == null ? "" : modelId, globalRatio, globalConf,
            exactCount, n, m, sceneAlignments, spanMap);
    }
}
