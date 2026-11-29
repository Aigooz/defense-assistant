package com.defense.assistant;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Selects a small, question-aware evidence pack from a full thesis document.
 * This avoids silently dropping the latter half of long Word documents.
 */
public final class TextEvidence {
    private static final int CHUNK_TARGET_CHARS = 820;
    private static final Set<String> QUERY_STOP_TERMS = new HashSet<>(Arrays.asList(
            "这个", "那个", "你的", "您的", "我们", "你们", "请问", "一下",
            "什么", "怎么", "如何", "是否", "能否", "可以", "有什", "么样",
            "为什", "为什么", "介绍", "谈谈", "认为", "觉得"
    ));

    private TextEvidence() {
    }

    private static final class Chunk {
        final int index;
        final String text;
        final int score;

        Chunk(int index, String text, int score) {
            this.index = index;
            this.text = text;
            this.score = score;
        }
    }

    /**
     * Builds a bounded prompt section containing the document opening plus the
     * highest-scoring passages from anywhere in the document.
     */
    public static String buildContext(String question, String source, int maxChars) {
        if (source == null || source.trim().isEmpty() || maxChars <= 0) return "";
        String normalized = normalizeLineEndings(source).trim();
        if (normalized.length() <= maxChars) return normalized;

        int frontBudget = Math.min(1500, Math.max(500, maxChars / 5));
        StringBuilder output = new StringBuilder(Math.min(maxChars + 160, normalized.length()));
        output.append("【资料开头】\n").append(normalized, 0, frontBudget).append("\n\n");

        List<Chunk> ranked = rankChunks(question, normalized);
        int snippets = 0;
        for (Chunk chunk : ranked) {
            if (chunk.score <= 0 || snippets >= 6 || output.length() >= maxChars - 120) break;
            if (chunk.text.length() < 24) continue;
            int remaining = maxChars - output.length();
            if (remaining < 180) break;
            String value = truncate(chunk.text, Math.min(CHUNK_TARGET_CHARS, remaining - 40));
            output.append("[S").append(snippets + 1).append("]\n")
                    .append(value).append("\n\n");
            snippets++;
        }

        if (snippets == 0 && normalized.length() > frontBudget + 240) {
            int tailStart = Math.max(frontBudget, normalized.length() - Math.min(1200, maxChars / 4));
            String tail = normalized.substring(tailStart).trim();
            if (output.length() + tail.length() + 20 <= maxChars) {
                output.append("【资料结尾】\n").append(tail).append("\n");
            }
        }

        return output.toString().trim();
    }

    /**
     * Returns short, human-readable passages for the offline answer outline.
     */
    public static List<String> findRelevantChunks(String question, String source, int limit) {
        if (source == null || source.trim().isEmpty() || limit <= 0) {
            return Collections.emptyList();
        }
        ArrayList<String> result = new ArrayList<>();
        for (Chunk chunk : rankChunks(question, normalizeLineEndings(source))) {
            if (chunk.score <= 0) break;
            if (result.size() >= limit) break;
            if (chunk.text.length() < 24) continue;
            result.add(truncate(chunk.text, 320));
        }
        return result;
    }

    /**
     * Produces a small prompt-ready evidence set for a spoken question, even
     * when the speech recognizer returns a long, noisy partial-result tail.
     */
    public static String buildSpokenContext(String spokenQuestion, String source, int maxChars) {
        String question = spokenQuestion == null ? "" : spokenQuestion.trim();
        if (source == null || source.trim().isEmpty() || maxChars <= 0) return "";
        String context = buildContext(question, source, maxChars);
        if (!context.isEmpty()) return context;
        return buildContext("", source, Math.min(maxChars, 2500));
    }

    /** Adds a stable source marker for model prompts without changing the
     * legacy short-document context contract. */
    public static String buildCitedContext(String spokenQuestion, String source, int maxChars) {
        String context = buildSpokenContext(spokenQuestion, source, maxChars);
        if (context.isEmpty() || context.startsWith("[S1]")) return context;
        return "[S1]\n" + context;
    }

    private static List<Chunk> rankChunks(String question, String source) {
        Set<String> terms = queryTerms(question);
        String compactQuestion = compact(question);
        ArrayList<Chunk> chunks = new ArrayList<>();
        int offset = 0;
        for (String text : splitIntoChunks(source)) {
            String value = text.trim();
            if (value.isEmpty()) continue;
            int score = score(terms, compactQuestion, compact(value));
            chunks.add(new Chunk(offset++, value, score));
        }
        chunks.sort(Comparator
                .comparingInt((Chunk chunk) -> chunk.score).reversed()
                .thenComparingInt(chunk -> chunk.index));
        return chunks;
    }

    private static int score(Set<String> terms, String compactQuestion, String compactChunk) {
        if (terms.isEmpty() || compactChunk.isEmpty()) return 0;
        int score = 0;
        for (String term : terms) {
            int weight = term.length() >= 3 ? 4 : 1;
            score += weight * Math.min(4, countOccurrences(compactChunk, term));
        }
        if (compactQuestion.length() >= 4 && compactChunk.contains(compactQuestion)) {
            score += 16;
        }
        return score;
    }

    private static Set<String> queryTerms(String question) {
        LinkedHashSet<String> terms = new LinkedHashSet<>();
        if (question == null) return terms;
        StringBuilder segment = new StringBuilder();
        for (int i = 0; i <= question.length(); i++) {
            char c = i < question.length() ? question.charAt(i) : ' ';
            if (Character.isLetterOrDigit(c)) {
                segment.append(Character.toLowerCase(c));
            } else {
                addSegmentTerms(segment.toString(), terms);
                segment.setLength(0);
            }
        }
        String normalizedQuestion = compact(question);
        for (String phrase : Arrays.asList(
                "创新点", "研究方法", "研究意义", "实验数据", "样本规模",
                "结论", "局限性", "不足", "贡献", "数据集", "验证方法"
        )) {
            if (normalizedQuestion.contains(phrase)) {
                terms.add(phrase);
            }
        }
        return terms;
    }

    private static void addSegmentTerms(String segment, Set<String> terms) {
        if (segment.length() < 2) return;
        boolean hasHan = false;
        for (int i = 0; i < segment.length(); i++) {
            if (Character.UnicodeScript.of(segment.charAt(i)) == Character.UnicodeScript.HAN) {
                hasHan = true;
                break;
            }
        }
        if (!hasHan) {
            addUsefulTerm(segment, terms);
            return;
        }
        for (int i = 0; i < segment.length() - 1; i++) {
            addUsefulTerm(segment.substring(i, i + 2), terms);
        }
    }

    private static void addUsefulTerm(String term, Set<String> terms) {
        if (term.length() < 2 || QUERY_STOP_TERMS.contains(term)) return;
        terms.add(term);
    }

    private static List<String> splitIntoChunks(String source) {
        ArrayList<String> chunks = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (String paragraph : source.split("\\n+")) {
            String value = paragraph.trim();
            if (value.isEmpty()) continue;
            if (value.length() > CHUNK_TARGET_CHARS * 2) {
                flushChunk(current, chunks);
                splitLongParagraph(value, chunks);
                continue;
            }
            if (current.length() > 0
                    && current.length() + value.length() + 1 > CHUNK_TARGET_CHARS) {
                flushChunk(current, chunks);
            }
            if (current.length() > 0) current.append('\n');
            current.append(value);
        }
        flushChunk(current, chunks);
        return chunks;
    }

    private static void splitLongParagraph(String value, List<String> chunks) {
        int start = 0;
        while (start < value.length()) {
            int end = Math.min(value.length(), start + CHUNK_TARGET_CHARS);
            if (end < value.length()) {
                int boundary = findBoundary(value, start, end);
                if (boundary > start + 180) end = boundary;
            }
            chunks.add(value.substring(start, end).trim());
            start = end;
        }
    }

    private static int findBoundary(String value, int start, int preferredEnd) {
        for (int i = preferredEnd; i > start + 180; i--) {
            char c = value.charAt(i - 1);
            if (c == '。' || c == '！' || c == '？' || c == ';' || c == '；'
                    || c == '.' || c == '!' || c == '?') {
                return i;
            }
        }
        return preferredEnd;
    }

    private static void flushChunk(StringBuilder current, List<String> chunks) {
        if (current.length() == 0) return;
        chunks.add(current.toString().trim());
        current.setLength(0);
    }

    private static String compact(String value) {
        if (value == null) return "";
        StringBuilder result = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (Character.isLetterOrDigit(c)) result.append(Character.toLowerCase(c));
        }
        return result.toString();
    }

    private static int countOccurrences(String text, String term) {
        int count = 0;
        int from = 0;
        while (from <= text.length() - term.length()) {
            int found = text.indexOf(term, from);
            if (found < 0) break;
            count++;
            from = found + Math.max(1, term.length());
        }
        return count;
    }

    private static String truncate(String value, int maxChars) {
        if (value.length() <= maxChars) return value;
        return value.substring(0, Math.max(0, maxChars)).trim() + "…";
    }

    private static String normalizeLineEndings(String value) {
        return value.replace("\r\n", "\n").replace('\r', '\n');
    }
}
