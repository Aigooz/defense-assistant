package com.defense.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AnswerDraftTest {
    @Test
    public void chunksArriveBeforeUiRefreshWithoutSchedulingDuplicates() {
        AnswerDraft draft = new AnswerDraft();

        assertTrue(draft.append("第一段"));
        assertFalse(draft.append("，第二段"));
        assertEquals("第一段，第二段", draft.snapshot());
        assertEquals("第一段，第二段", draft.consumeForUi());
    }

    @Test
    public void chunkAfterRenderedRefreshSchedulesAnotherRefresh() {
        AnswerDraft draft = new AnswerDraft();
        assertTrue(draft.append("A"));
        assertEquals("A", draft.consumeForUi());

        assertTrue(draft.append("B"));
        assertEquals("AB", draft.snapshot());
    }

    @Test
    public void stopCanSnapshotChunkThatHasNotRenderedYet() {
        AnswerDraft draft = new AnswerDraft();
        assertTrue(draft.append("已收到但界面尚未刷新"));

        assertEquals("已收到但界面尚未刷新", draft.snapshot());
    }
}
