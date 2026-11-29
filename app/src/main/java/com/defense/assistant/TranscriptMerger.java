package com.defense.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Deduplicates overlapping snapshots exported repeatedly by external notes apps. */
final class TranscriptMerger {
    private static final int MIN_PARTIAL_OVERLAP_CHARS = 12;
    private static final Set<String> ENTRY_MARKERS = new HashSet<>(Arrays.asList(
            "分享", "剪贴板", "转写", "考官", "老师", "学生", "本人", "我", "未标记"
    ));
    private static final Set<String> TRANSCRIPT_HEADERS = new HashSet<>(Arrays.asList(
            "分享转写：", "剪贴板转写："
    ));

    static final class MergeResult {
        final boolean hasOverlap;
        final boolean duplicate;
        final String addition;

        MergeResult(boolean hasOverlap, boolean duplicate, String addition) {
            this.hasOverlap = hasOverlap;
            this.duplicate = duplicate;
            this.addition = addition == null ? "" : addition;
        }
    }

    private TranscriptMerger() {
    }

    static MergeResult mergeSnapshot(String existing, String incoming) {
        String oldText = stripAppEntryHeaders(normalize(existing));
        String newText = stripAppEntryHeaders(normalize(incoming));
        if (newText.isEmpty()) return new MergeResult(false, true, "");
        if (oldText.isEmpty()) return new MergeResult(false, false, newText);

        List<String> oldLines = lines(oldText);
        List<String> newLines = lines(newText);
        MergeMatch best = findBestMatch(oldLines, newLines);
        if (best != null) {
            return mergeAtMatch(best, oldLines, newLines);
        }
        MergeMatch suffix = findSuffixMatch(oldText, newText);
        if (suffix != null && suffix.matchedChars >= 24) {
            return mergeAtMatch(suffix, oldLines, newLines);
        }
        return new MergeResult(false, false, newText);
    }

    private static final class MergeMatch {
        final int matched;
        final int matchedChars;

        MergeMatch(int matched, int matchedChars) {
            this.matched = matched;
            this.matchedChars = matchedChars;
        }
    }

    private static MergeMatch findBestMatch(List<String> oldLines, List<String> newLines) {
        int bestMatched = 0;
        int bestChars = 0;
        for (int start = 0; start < oldLines.size(); start++) {
            if (!oldLines.get(start).equals(newLines.get(0))) continue;
            int matched = 0;
            int chars = 0;
            while (start + matched < oldLines.size()
                    && matched < newLines.size()
                    && oldLines.get(start + matched).equals(newLines.get(matched))) {
                chars += newLines.get(matched).length();
                matched++;
            }
            if (start + matched == oldLines.size() && matched > bestMatched) {
                bestMatched = matched;
                bestChars = chars;
            }
        }

        if (bestMatched == 0) return null;
        if (bestMatched == newLines.size() || bestChars >= MIN_PARTIAL_OVERLAP_CHARS
                || bestMatched >= 2) {
            return new MergeMatch(bestMatched, bestChars);
        }
        return null;
    }

    private static MergeResult mergeAtMatch(MergeMatch match, List<String> oldLines, List<String> newLines) {
        int bestMatched = match.matched;
        if (bestMatched >= newLines.size()) {
            return new MergeResult(true, true, "");
        }
        String addition = String.join("\n", newLines.subList(bestMatched, newLines.size()));
        return new MergeResult(true, false, addition);
    }

    private static MergeMatch findSuffixMatch(String oldText, String newText) {
        if (oldText.isEmpty() || newText.isEmpty()) return null;
        int oldLineCount = lines(oldText).size();
        int newLineCount = lines(newText).size();
        int max = Math.min(oldText.length(), newText.length());
        for (int length = max; length >= MIN_PARTIAL_OVERLAP_CHARS; length--) {
            if (!oldText.regionMatches(oldText.length() - length, newText, 0, length)) continue;
            String suffix = oldText.substring(oldText.length() - length);
            MergeMatch match = alignSuffixToLineCount(suffix, oldText, oldLineCount, newLineCount);
            if (match != null) return match;
        }
        return null;
    }

    private static MergeMatch alignSuffixToLineCount(String suffix, String oldText,
                                                    int oldLineCount, int newLineCount) {
        String candidatePrefix = oldText.substring(0, oldText.length() - suffix.length());
        int boundary = candidatePrefix.lastIndexOf('\n');
        if (boundary < 0) return new MergeMatch(oldLineCount, suffix.length());
        int consumedSuffixLines = lines(suffix).size();
        int matchedLines = Math.min(oldLineCount, consumedSuffixLines);
        int remainingNewLines = newLineCount - matchedLines;
        if (remainingNewLines <= 0) return new MergeMatch(Math.min(oldLineCount, newLineCount), suffix.length());
        return new MergeMatch(matchedLines, suffix.length());
    }

    private static String stripAppEntryHeaders(String text) {
        ArrayList<String> result = new ArrayList<>();
        for (String line : lines(text)) {
            if (startsEntryHeader(line)) continue;
            result.add(line);
        }
        return String.join("\n", result);
    }

    private static boolean startsEntryHeader(String line) {
        String value = line.trim();
        for (String header : TRANSCRIPT_HEADERS) {
            if (value.startsWith(header)) return true;
        }
        for (String marker : ENTRY_MARKERS) {
            if (!value.startsWith(marker)) continue;
            return value.contains("转写") && value.endsWith("：");
        }
        return false;
    }

    private static List<String> lines(String text) {
        ArrayList<String> result = new ArrayList<>();
        Collections.addAll(result, text.split("\\n+"));
        return result;
    }

    private static String normalize(String text) {
        return text == null ? "" : text.replace("\r\n", "\n").replace('\r', '\n').trim();
    }
}
