package com.defense.assistant;

/**
 * Thread-safe buffer for streamed answer text. The UI receives at most one
 * refresh at a time, while stop/cancel paths can always snapshot every chunk
 * that has already arrived.
 */
final class AnswerDraft {
    private final StringBuilder text = new StringBuilder();
    private boolean uiRefreshPending;

    synchronized boolean append(String chunk) {
        if (chunk == null || chunk.isEmpty()) return false;
        text.append(chunk);
        if (uiRefreshPending) return false;
        uiRefreshPending = true;
        return true;
    }

    synchronized String snapshot() {
        return text.toString();
    }

    synchronized String consumeForUi() {
        uiRefreshPending = false;
        return text.toString();
    }

    synchronized void finishUiRefreshes() {
        uiRefreshPending = false;
    }
}
