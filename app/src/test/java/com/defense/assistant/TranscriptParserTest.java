package com.defense.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TranscriptParserTest {
    @Test
    public void keepsLatestLabeledExaminerQuestion() {
        String transcript = "老师：请你介绍一下研究创新点？\n"
                + "学生：我的创新点包括分段检索。\n"
                + "考官：实验数据是否支持你的结论？\n"
                + "学生：目前有初步数据。";

        TranscriptParser.Result result = TranscriptParser.parse(transcript);

        assertTrue(result.hasExaminerLabel);
        assertEquals("实验数据是否支持你的结论？", result.candidateQuestion);
        assertTrue(result.normalizedText.contains("考官：实验数据是否支持你的结论？"));
        assertTrue(result.normalizedText.contains("我：目前有初步数据。"));
    }

    @Test
    public void detectsCommonChineseQuestionForms() {
        assertTrue(TranscriptParser.looksLikeQuestion("请谈谈你的研究方法"));
        assertTrue(TranscriptParser.looksLikeQuestion("这个结果有什么局限"));
        assertTrue(TranscriptParser.looksLikeQuestion("能否说明样本规模？"));
        assertTrue(TranscriptParser.looksLikeQuestion("训练集有多少条样本"));
        assertTrue(TranscriptParser.looksLikeQuestion("你为什么选择这个模型"));
        assertTrue(TranscriptParser.looksLikeQuestion("你说说你的判断依据"));
        assertTrue(TranscriptParser.looksLikeQuestion("请解释一下验证方法"));
        assertTrue(TranscriptParser.looksLikeQuestion("请阐述该方法的技术路线"));
        assertTrue(TranscriptParser.looksLikeQuestion("请展开说说实验条件"));
        assertTrue(TranscriptParser.looksLikeQuestion("请介绍你的研究创新点"));
        assertTrue(TranscriptParser.looksLikeQuestion("请描述一下样本采集流程"));
        assertTrue(TranscriptParser.looksLikeQuestion("你说一下判断依据"));
        assertTrue(TranscriptParser.looksLikeQuestion("这个方案和基线有什么区别"));
        assertTrue(TranscriptParser.looksLikeQuestion("请汇报目前完成的工作"));
    }

    @Test
    public void doesNotTreatOrdinaryExaminerStatementsAsQuestions() {
        assertFalse(TranscriptParser.looksLikeQuestion("你说得不错"));
        assertFalse(TranscriptParser.looksLikeQuestion("创新点已经讲过了"));
    }

    @Test
    public void unlabeledTranscriptDoesNotPretendToKnowTheSpeaker() {
        TranscriptParser.Result result = TranscriptParser.parse(
                "你介绍一下研究背景。\n这个问题的数据从哪里来？");

        assertFalse(result.hasExaminerLabel);
        assertTrue(result.normalizedText.startsWith("未标记："));
        assertEquals("这个问题的数据从哪里来？", result.candidateQuestion);
    }

    @Test
    public void recognizesCommonMachineSpeakerLabels() {
        TranscriptParser.Result result = TranscriptParser.parse(
                "Speaker 1: What is the main limitation?\n"
                        + "Speaker 2: The current prototype needs more testing.");

        assertTrue(result.hasExaminerLabel);
        assertEquals("What is the main limitation?", result.candidateQuestion);
        assertTrue(result.normalizedText.contains("考官：What is the main limitation?"));
        assertTrue(result.normalizedText.contains("我：The current prototype needs more testing."));
    }

    @Test
    public void keepsMultipleQuestionsFromOneExaminerTurn() {
        TranscriptParser.Result result = TranscriptParser.parse(
                "考官：你的主要创新点是什么？有哪些局限？下一步怎么验证？");

        assertEquals("你的主要创新点是什么？\n有哪些局限？\n下一步怎么验证？",
                result.candidateQuestion);
    }

    @Test
    public void keepsTrailingQuestionBlockAfterExaminerContextLine() {
        TranscriptParser.Result result = TranscriptParser.parse(
                "老师：我先补充一句背景。\n"
                        + "请说明你的研究方法。\n"
                        + "有哪些局限？");

        assertEquals("请说明你的研究方法。\n有哪些局限？",
                result.candidateQuestion);
    }

    @Test
    public void questionKeyIgnoresFormattingButKeepsDifferentQuestionsDistinct() {
        assertEquals(
                TranscriptParser.questionKey("请说明你的研究方法？"),
                TranscriptParser.questionKey("请说明你的研究方法。"));
        assertFalse(
                TranscriptParser.questionKey("有哪些局限？")
                        .equals(TranscriptParser.questionKey("下一步怎么验证？")));
    }
}
