package com.defense.assistant;

import java.net.URI;
import java.util.Locale;

/** Normalizes and validates OpenAI-compatible chat-completions endpoints. */
final class ModelEndpoint {
    private ModelEndpoint() {
    }

    static boolean isSafe(String endpoint, String key) {
        return isSafe(endpoint, key, false);
    }

    static boolean isSafe(String endpoint, String key, boolean allowPrivateCleartext) {
        if (endpoint == null || endpoint.trim().isEmpty()) return true;
        URI uri;
        try {
            uri = new URI(endpoint.trim());
        } catch (Exception ignored) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null || uri.getHost() == null) return false;
        if (!"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) return false;
        if ("https".equalsIgnoreCase(scheme)) return true;
        return allowPrivateCleartext && isPrivateHost(uri.getHost());
    }

    static String completionsUrl(String endpoint) {
        if (endpoint == null || endpoint.trim().isEmpty()) return "";
        String value = endpoint.trim();
        if (value.indexOf('#') >= 0) return null;
        try {
            URI uri = new URI(value);
            String scheme = uri.getScheme();
            if (scheme == null || uri.getHost() == null
                    || !"http".equalsIgnoreCase(scheme) && !"https".equalsIgnoreCase(scheme)) {
                return null;
            }
        } catch (Exception ignored) {
            return null;
        }

        int queryIndex = value.indexOf('?');
        String path = queryIndex >= 0 ? value.substring(0, queryIndex) : value;
        String query = queryIndex >= 0 ? value.substring(queryIndex) : "";
        while (path.endsWith("/")) path = path.substring(0, path.length() - 1);
        if (path.isEmpty()) return null;
        if (!path.toLowerCase(Locale.ROOT).endsWith("/chat/completions")) {
            path += "/chat/completions";
        }
        return path + query;
    }

    private static boolean isPrivateHost(String host) {
        String value = host.toLowerCase(Locale.ROOT);
        if ("localhost".equals(value) || "::1".equals(value) || "[::1]".equals(value)
                || "0.0.0.0".equals(value)) return true;
        String[] parts = value.split("\\.");
        if (parts.length != 4) return false;
        int[] octets = new int[4];
        try {
            for (int i = 0; i < parts.length; i++) {
                octets[i] = Integer.parseInt(parts[i]);
                if (octets[i] < 0 || octets[i] > 255) return false;
            }
        } catch (NumberFormatException ignored) {
            return false;
        }
        return octets[0] == 10
                || octets[0] == 127
                || octets[0] == 169 && octets[1] == 254
                || octets[0] == 192 && octets[1] == 168
                || octets[0] == 172 && octets[1] >= 16 && octets[1] <= 31;
    }
}
