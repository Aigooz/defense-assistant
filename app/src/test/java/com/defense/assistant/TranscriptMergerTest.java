package com.defense.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class TranscriptMergerTest {
    @Test
    public void repeatedFullExportIsRecognizedAsDuplicate() {
        String first = "老师：请介绍创新点？\n学生：我做了分段检索。";
        TranscriptMerger.MergeResult result = TranscriptMerger.mergeSnapshot(first, first);

        assertTrue(result.hasOverlap);
        assertTrue(result.duplicate);
        assertEquals("", result.addition);
    }

    @Test
    public void longerSnapshotAppendsOnlyNewTurns() {
        String first = "老师：请介绍创新点？\n学生：我做了分段检索。";
        String second = first + "\n老师：有哪些局限？";
        TranscriptMerger.MergeResult result = TranscriptMerger.mergeSnapshot(first, second);

        assertTrue(result.hasOverlap);
        assertFalse(result.duplicate);
        assertEquals("老师：有哪些局限？", result.addition);
    }

    @Test
    public void unrelatedTranscriptIsKeptSeparate() {
        TranscriptMerger.MergeResult result = TranscriptMerger.mergeSnapshot(
                "老师：第一个问题？", "老师：完全不同的第二个问题？");

        assertFalse(result.hasOverlap);
        assertFalse(result.duplicate);
        assertEquals("老师：完全不同的第二个问题？", result.addition);
    }

    @Test
    public void stripsImportHeadersBeforeComparingSnapshots() {
        String existing = "分享转写（已识别说话人标签，请核对）：\n"
                + "老师：请介绍创新点？\n学生：我做了分段检索。";
        String incoming = "分享转写（已识别说话人标签，请核对）：\n"
                + "老师：请介绍创新点？\n学生：我做了分段检索。\n老师：有哪些局限？";

        TranscriptMerger.MergeResult result = TranscriptMerger.mergeSnapshot(existing, incoming);

        assertTrue(result.hasOverlap);
        assertFalse(result.duplicate);
        assertEquals("老师：有哪些局限？", result.addition);
    }

    @Test
    public void detectsIncomingSnapshotStartingWithOlderTail() {
        String existing = "老师：请介绍研究背景，这部分内容比较长。\n学生：我的回答是分段检索。";
        String incoming = "学生：我的回答是分段检索。\n老师：有哪些局限？";

        TranscriptMerger.MergeResult result = TranscriptMerger.mergeSnapshot(existing, incoming);

        assertTrue(result.hasOverlap);
        assertFalse(result.duplicate);
        assertEquals("老师：有哪些局限？", result.addition);
    }

    @Test
    public void repeatedExportWithDifferentEntryHeaderIsStillDuplicate() {
        String existing = "分享转写（已识别说话人标签，请核对）：\n老师：请介绍创新点？";
        String incoming = "剪贴板转写（未区分说话人）：\n老师：请介绍创新点？";

        TranscriptMerger.MergeResult result = TranscriptMerger.mergeSnapshot(existing, incoming);

        assertTrue(result.duplicate);
        assertEquals("", result.addition);
    }
}
