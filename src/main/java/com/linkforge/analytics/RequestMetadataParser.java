package com.linkforge.analytics;

import java.net.URI;
import java.time.Instant;
import java.util.Locale;

final class RequestMetadataParser {
    private static final String UNKNOWN = "Unknown";

    static ClickEventData parse(long id, Instant time, String referer, String agent) {
        String ua = agent == null || agent.length() > 1024 ? "" : agent.toLowerCase(Locale.ROOT);
        String browser = ua.contains("edg/") || ua.contains("edga/") || ua.contains("edgios/") ? "Edge"
                : ua.contains("opr/") ? "Opera"
                : ua.contains("firefox/") || ua.contains("fxios/") ? "Firefox"
                : ua.contains("chrome/") || ua.contains("crios/") ? "Chrome"
                : ua.contains("safari/") ? "Safari" : UNKNOWN;
        boolean ios = ua.contains("iphone") || ua.contains("ipad") || ua.contains("ipod");
        String os = ios ? "iOS" : ua.contains("android") ? "Android"
                : ua.contains("windows") ? "Windows" : ua.contains("macintosh") ? "macOS"
                : ua.contains("linux") ? "Linux" : UNKNOWN;
        String device = ua.contains("ipad") || ua.contains("tablet")
                || (os.equals("Android") && !ua.contains("mobile")) ? "Tablet"
                : ios || ua.contains("mobile") ? "Mobile"
                : UNKNOWN.equals(os) ? UNKNOWN : "Desktop";
        return new ClickEventData(id, time, domain(referer), browser, os, device);
    }

    private static String domain(String raw) {
        if (raw == null || raw.length() > 2048) {
            return UNKNOWN;
        }
        try {
            URI uri = URI.create(raw);
            String host = uri.getHost();
            if (!("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()))
                    || uri.getRawUserInfo() != null || host == null || uri.getPort() > 65535) {
                return UNKNOWN;
            }
            if (host.endsWith(".")) {
                host = host.substring(0, host.length() - 1);
            }
            // Require a DNS-style name with an alphabetic final label. Never resolve it.
            int dot = host.lastIndexOf('.');
            if (host.length() > 253 || dot < 1 || !host.substring(dot + 1).matches("[A-Za-z][A-Za-z0-9-]{0,62}")) {
                return UNKNOWN;
            }
            return host.toLowerCase(Locale.ROOT);
        } catch (IllegalArgumentException invalid) {
            return UNKNOWN;
        }
    }
}
