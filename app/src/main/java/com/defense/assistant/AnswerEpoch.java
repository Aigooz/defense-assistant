package com.defense.assistant;

/**
 * Guards answer work with a monotonically increasing epoch. A request becomes
 * stale as soon as another request starts or the surrounding context changes.
 */
final class AnswerEpoch {
    static final class Token {
        private final long requestId;
        private final long contextVersion;

        Token(long requestId, long contextVersion) {
            this.requestId = requestId;
            this.contextVersion = contextVersion;
        }
    }

    private long contextVersion;
    private long requestSequence;
    private Token active;

    synchronized Token begin() {
        contextVersion++;
        active = new Token(++requestSequence, contextVersion);
        return active;
    }

    synchronized void invalidate() {
        contextVersion++;
        active = null;
    }

    synchronized void cancelActive() {
        active = null;
    }

    synchronized boolean isCurrent(Token token) {
        return token != null && token == active && token.contextVersion == contextVersion;
    }

    synchronized void complete(Token token) {
        if (token == active) active = null;
    }

    synchronized boolean hasActive() {
        return active != null;
    }
}
