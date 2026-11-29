package com.defense.assistant;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class AnswerEpochTest {
    @Test
    public void newRequestImmediatelyInvalidatesOlderRequest() {
        AnswerEpoch epoch = new AnswerEpoch();
        AnswerEpoch.Token oldToken = epoch.begin();
        assertTrue(epoch.isCurrent(oldToken));

        AnswerEpoch.Token newToken = epoch.begin();
        assertFalse(epoch.isCurrent(oldToken));
        assertTrue(epoch.isCurrent(newToken));
    }

    @Test
    public void contextChangeAndCancelBothInvalidateActiveRequest() {
        AnswerEpoch epoch = new AnswerEpoch();
        AnswerEpoch.Token first = epoch.begin();
        epoch.invalidate();
        assertFalse(epoch.isCurrent(first));

        AnswerEpoch.Token second = epoch.begin();
        epoch.cancelActive();
        assertFalse(epoch.isCurrent(second));
    }

    @Test
    public void duplicateCallbacksCannotReviveCompletedRequest() {
        AnswerEpoch epoch = new AnswerEpoch();
        AnswerEpoch.Token token = epoch.begin();
        epoch.complete(token);
        assertFalse(epoch.isCurrent(token));
    }
}
