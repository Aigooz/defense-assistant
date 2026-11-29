package com.defense.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Checks the state transition a stale streaming response must lose to.
 * The activity keeps a context version and request identity; this mirrors the
 * same rule so it can be verified without booting an Android activity.
 */
public class AnswerContextInvariantTest {
    private static final class Request {
        boolean cancelled;
        final int contextVersion;

        Request(int contextVersion) {
            this.contextVersion = contextVersion;
        }
    }

    private static final class AnswerState {
        int contextVersion;
        Request active;

        boolean isCurrent(Request request, int renderedContextVersion) {
            return active == request
                    && !request.cancelled
                    && contextVersion == renderedContextVersion;
        }

        void invalidate() {
            contextVersion++;
            if (active != null) active.cancelled = true;
            active = null;
        }
    }

    @Test
    public void staleChunkCannotOverwriteQuestionAfterContextChanges() {
        AnswerState state = new AnswerState();
        Request oldRequest = new Request(state.contextVersion);
        state.active = oldRequest;
        int oldRenderedVersion = state.contextVersion;

        state.invalidate();
        Request newRequest = new Request(state.contextVersion);
        state.active = newRequest;
        int newRenderedVersion = state.contextVersion;

        assertFalse(state.isCurrent(oldRequest, oldRenderedVersion));
        assertTrue(state.isCurrent(newRequest, newRenderedVersion));
        assertEquals(1, state.contextVersion);
    }

    @Test
    public void cancellingOneRequestDoesNotMakeANewerOneCurrent() {
        AnswerState state = new AnswerState();
        Request request = new Request(state.contextVersion);
        state.active = request;
        request.cancelled = true;

        assertFalse(state.isCurrent(request, state.contextVersion));
    }

    @Test
    public void startingBWhileRenderingAKeepsAStale() {
        AnswerState state = new AnswerState();
        Request requestA = new Request(state.contextVersion);
        state.active = requestA;
        int renderedA = state.contextVersion;

        Request requestB = new Request(state.contextVersion);
        state.active = requestB;

        assertFalse(state.isCurrent(requestA, renderedA));
        assertTrue(state.isCurrent(requestB, state.contextVersion));
    }
}
