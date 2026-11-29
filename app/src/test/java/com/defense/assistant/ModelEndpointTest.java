package com.defense.assistant;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ModelEndpointTest {
    @Test
    public void normalizesTrailingSlashesWithoutDoublingCompletionsPath() {
        assertEquals("https://example.com/v1/chat/completions",
                ModelEndpoint.completionsUrl("https://example.com/v1/"));
        assertEquals("https://example.com/v1/chat/completions",
                ModelEndpoint.completionsUrl("https://example.com/v1/chat/completions/"));
        assertEquals("https://example.com/v1/chat/completions?api-version=1",
                ModelEndpoint.completionsUrl("https://example.com/v1/?api-version=1"));
    }

    @Test
    public void releaseRequiresHttpsAndDebugAllowsPrivateDevelopmentServer() {
        assertTrue(ModelEndpoint.isSafe("https://api.example.com/v1", "secret"));
        assertFalse(ModelEndpoint.isSafe("http://192.168.1.20:11434/v1", "local-key"));
        assertTrue(ModelEndpoint.isSafe("http://192.168.1.20:11434/v1", "local-key", true));
        assertTrue(ModelEndpoint.isSafe("http://localhost:1234/v1", "local-key", true));
        assertFalse(ModelEndpoint.isSafe("http://api.example.com/v1", "secret", true));
        assertFalse(ModelEndpoint.isSafe("http://api.example.com/v1", "secret"));
        assertFalse(ModelEndpoint.isSafe("ftp://example.com/v1", "secret"));
        assertFalse(ModelEndpoint.isSafe("not a url", "secret"));
    }

    @Test
    public void rejectsInvalidUrlsAndFragments() {
        assertNull(ModelEndpoint.completionsUrl("not a url"));
        assertNull(ModelEndpoint.completionsUrl("https://example.com/v1#fragment"));
    }
}
