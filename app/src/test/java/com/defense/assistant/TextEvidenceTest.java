package com.defense.assistant;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.List;

import org.junit.Test;

public class TextEvidenceTest {
    @Test
    public void retrievesRelevantPassageFromLatePartOfLongDocument() {
        StringBuilder source = new StringBuilder();
        for (int i = 0; i < 800; i++) {
            source.append("研究背景段落").append(i)
                    .append("：这里介绍行业背景、问题定义与文献综述，不包含主要创新结论。\n");
        }
        source.append("主要创新点：提出一种面向答辩场景的分段检索方法，")
                .append("能够从长篇论文中定位与当前问题相关的证据。\n");

        String context = TextEvidence.buildContext(
                "你的主要创新点是什么？", source.toString(), 4000);
        List<String> passages = TextEvidence.findRelevantChunks(
                "你的主要创新点是什么？", source.toString(), 3);

        assertTrue(context.contains("提出一种面向答辩场景的分段检索方法"));
        assertTrue(context.length() <= 4300);
        assertFalse(passages.isEmpty());
        assertTrue(context.contains("主要创新点"));
    }

    @Test
    public void returnsWholeDocumentWhenItFitsTheBudget() {
        String source = "摘要：本文研究在线答辩辅助。\n方法：采用分段检索与语音转写。";
        assertTrue(source.equals(TextEvidence.buildContext("研究方法是什么？", source, 12000)));
    }

    @Test
    public void spokenContextKeepsFrontWhenRecognitionTailHasNoMatchingTerms() {
        String source = "研究结论：真实答辩样本不足，需要扩大验证。\n"
                + "下一步计划：增加跨设备测试，并记录延迟和识别错误率。";
        String context = TextEvidence.buildSpokenContext(
                "零丁洋里叹零丁洋里叹零丁洋里叹零丁洋里叹零丁",
                source,
                12000);

        assertTrue(context.contains("研究结论"));
        assertTrue(context.contains("下一步计划"));
    }

    @Test
    public void citedContextAlwaysHasStableSourceMarker() {
        String context = TextEvidence.buildCitedContext(
                "研究方法是什么？", "研究方法：采用分段检索。", 12000);
        assertTrue(context.startsWith("[S1]"));
        assertTrue(context.contains("研究方法"));
    }
}
