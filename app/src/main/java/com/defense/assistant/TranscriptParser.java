package com.defense.assistant;

import java.util.ArrayList;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses a 小V帮记 share transcript into examiner/student turns. */
public final class TranscriptParser {
    private static final Pattern SPEAKER_MARKER = Pattern.compile(
            "^(?:(?:\\[[^\\]]+\\]|\\d{1,2}:\\d{2}(?::\\d{2})?)\\s*)?"
                    + "(答辩老师|老师提问|考官提问|答辩委员|评委|老师|考官|委员|"
                    + "答辩人|学生回答|学生|本人回答|本人|我|主持人|"
                    + "Speaker\\s*[12A-Za-z]?)\\s*[:：]\\s*(.*)$",
            Pattern.CASE_INSENSITIVE);

    private TranscriptParser() {
    }

    public static final class Result {
        public final String normalizedText;
        public final String candidateQuestion;
        public final boolean hasExaminerLabel;

        Result(String normalizedText, String candidateQuestion, boolean hasExaminerLabel) {
            this.normalizedText = normalizedText;
            this.candidateQuestion = candidateQuestion;
            this.hasExaminerLabel = hasExaminerLabel;
        }
    }

    private static final class Turn {
        final String speaker;
        final String text;

        Turn(String speaker, String text) {
            this.speaker = speaker;
            this.text = text;
        }
    }

    public static Result parse(String text) {
        ArrayList<Turn> turns = new ArrayList<>();
        StringBuilder normalized = new StringBuilder();
        String speaker = "";
        boolean hasExaminer = false;
        boolean hasSpeakerLabels = false;

        for (String rawLine : text.split("\\R+")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            Matcher match = SPEAKER_MARKER.matcher(line);
            if (match.matches()) {
                hasSpeakerLabels = true;
                String markerText = match.group(1);
                String value = match.group(2).trim();
                if (isExaminer(markerText)) {
                    speaker = "考官";
                    hasExaminer = true;
                } else {
                    speaker = "我";
                }
                if (!value.isEmpty()) turns.add(new Turn(speaker, value));
            } else if (!turns.isEmpty() && !speaker.isEmpty()) {
                Turn previous = turns.remove(turns.size() - 1);
                turns.add(new Turn(previous.speaker, previous.text + " " + line));
            } else {
                turns.add(new Turn("未标记", line));
            }
        }

        String candidate = "";
        String lastExaminerText = "";
        for (Turn turn : turns) {
            if (normalized.length() > 0) normalized.append('\n');
            normalized.append(turn.speaker).append("：").append(turn.text);
            if ("考官".equals(turn.speaker)) {
                lastExaminerText = turn.text;
                String question = chooseQuestion(turn.text);
                if (looksLikeQuestion(question)) candidate = question;
            }
        }
        if (candidate.isEmpty() && hasExaminer) candidate = chooseQuestion(lastExaminerText);
        if (candidate.isEmpty() && !hasSpeakerLabels) candidate = chooseLatestQuestionLine(text);
        return new Result(normalized.toString(), candidate, hasExaminer);
    }

    public static boolean looksLikeQuestion(String text) {
        if (text == null || text.trim().isEmpty()) return false;
        String value = text.trim();
        if (value.contains("？") || value.contains("?")) return true;
        for (String cue : new String[]{
                "为什么", "为何", "如何", "怎样", "怎么", "请问",
                "请谈谈", "请说明", "请解释", "解释一下", "讲一下", "讲解一下",
                "介绍一下", "请介绍", "请描述", "描述一下", "请汇报", "汇报一下",
                "请陈述", "陈述一下", "请复述", "复述一下", "你说一下",
                "谈谈", "说说你的", "说一说", "举个例子", "请举例",
                "请阐述", "请论述", "请分析", "请评价", "请对比", "请补充",
                "请展开", "请讲讲", "请简述", "请概括", "请回答", "请结合",
                "说明一下", "分析一下", "展开说说", "具体谈谈", "具体说明",
                "能否", "是否", "你认为", "是什么", "有哪些", "有什么",
                "能不能", "可不可以", "多少", "多大", "多久", "哪一",
                "哪些", "哪个", "局限在哪里", "有何局限", "不足之处",
                "创新点在哪里", "创新点是什么", "研究意义是什么",
                "研究意义在哪里", "依据是什么", "判断依据", "证据是什么",
                "依据在哪里", "理由是什么", "原因是什么", "有何区别",
                "有什么区别", "优缺点", "有何风险", "具体说明", "有何",
                "你怎么看", "如何看待", "你的看法"
        }) {
            if (value.contains(cue)) return true;
        }
        return false;
    }

    /**
     * Stable identity for duplicate recognizer results. Formatting changes
     * should not cause a completed answer to be discarded and regenerated.
     */
    public static String questionKey(String text) {
        if (text == null) return "";
        StringBuilder key = new StringBuilder(text.length());
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c)) key.append(Character.toLowerCase(c));
        }
        return key.toString();
    }

    private static boolean isExaminer(String marker) {
        String compact = marker == null ? "" : marker.replaceAll("\\s+", "");
        return "答辩老师".equals(marker) || "老师提问".equals(marker)
                || "考官提问".equals(marker) || "老师".equals(marker)
                || "考官".equals(marker) || "答辩委员".equals(marker)
                || "评委".equals(marker) || "委员".equals(marker)
                || "speaker1".equalsIgnoreCase(compact) || "speakera".equalsIgnoreCase(compact);
    }

    private static String chooseQuestion(String text) {
        String cleaned = stripQuestionLabel(text == null ? "" : text);
        ArrayList<String> sentences = new ArrayList<>();
        for (String line : cleaned.split("\\R+")) {
            for (String sentence : splitSentences(line)) {
                String value = sentence.trim();
                if (!value.isEmpty()) sentences.add(value);
            }
        }

        int firstQuestion = sentences.size();
        while (firstQuestion > 0) {
            String candidate = sentences.get(firstQuestion - 1);
            if (candidate.length() < 6 || !looksLikeQuestion(candidate)) break;
            firstQuestion--;
        }
        if (firstQuestion < sentences.size()) {
            return joinQuestions(new ArrayList<>(
                    sentences.subList(firstQuestion, sentences.size())));
        }

        for (int i = sentences.size() - 1; i >= 0; i--) {
            String sentence = sentences.get(i);
            if (sentence.length() >= 6) {
                return sentence.length() > 240 ? sentence.substring(0, 240) : sentence;
            }
        }
        return cleaned.length() > 240 ? cleaned.substring(0, 240) : cleaned;
    }

    private static String chooseLatestQuestionLine(String text) {
        String[] lines = text == null ? new String[0] : text.split("\\R+");
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = stripQuestionLabel(lines[i]);
            if (line.length() >= 6 && looksLikeQuestion(line)) return line;
        }
        for (int i = lines.length - 1; i >= 0; i--) {
            String line = stripQuestionLabel(lines[i]);
            if (line.length() >= 6) return line.length() > 240 ? line.substring(0, 240) : line;
        }
        return text == null ? "" : text.length() > 240 ? text.substring(0, 240) : text;
    }

    private static String joinQuestions(ArrayList<String> questions) {
        StringBuilder result = new StringBuilder();
        for (String source : questions) {
            String[] newlineParts = source.split("\\R+");
            for (String line : newlineParts) {
                for (String question : splitSentences(line)) {
                    String value = question.trim();
                    if (value.length() < 6) continue;
                    if (result.length() > 0) result.append('\n');
                    result.append(value);
                    if (result.length() >= 300) break;
                }
                if (result.length() >= 300) break;
            }
            if (result.length() >= 300) break;
        }
        if (result.length() > 300) {
            String compact = result.substring(0, 300).trim();
            int lastQuestionMark = Math.max(compact.lastIndexOf('？'), compact.lastIndexOf('?'));
            return lastQuestionMark >= 40 ? compact.substring(0, lastQuestionMark + 1) : compact + "…";
        }
        return result.toString().trim();
    }

    private static String[] splitSentences(String text) {
        ArrayList<String> result = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            current.append(c);
            if (c == '？' || c == '?' || c == '！' || c == '!' || c == '。') {
                result.add(current.toString());
                current.setLength(0);
            }
        }
        if (current.length() > 0) result.add(current.toString());
        return result.toArray(new String[0]);
    }

    private static String stripQuestionLabel(String line) {
        return line.trim().replaceFirst("^(老师提问|考官提问|老师|考官|提问)\\s*[:：]\\s*", "");
    }
}
