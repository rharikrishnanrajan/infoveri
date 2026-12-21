package com.legaldms.dmsbackend.security;

import jakarta.servlet.http.HttpServletRequest;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.regex.Pattern;

/**
 * Resolves a client address suitable for PostgreSQL's inet type.
 * Invalid or non-IP values are discarded instead of failing an audit insert.
 */
public final class ClientIpResolver {

    private static final Pattern IPV4 = Pattern.compile("^\\d{1,3}(?:\\.\\d{1,3}){3}$");
    private static final Pattern IPV6 = Pattern.compile("^[0-9a-fA-F:.]+$");

    private ClientIpResolver() {
    }

    public static String resolve(HttpServletRequest request) {
        String remoteAddr = sanitize(request.getRemoteAddr());
        if (remoteAddr != null && !isTrustedProxy(remoteAddr)) {
            // Direct connection from a public client: do not trust forwarded headers.
            return remoteAddr;
        }

        String forwarded = request.getHeader("X-Forwarded-For");
        if (forwarded != null && !forwarded.isBlank()) {
            // Behind AWS ALB (or a reverse proxy), the proxy appends the real client IP
            // to the right end of X-Forwarded-For. Reading from the right prevents
            // clients from spoofing their IP by prepending a fake X-Forwarded-For value.
            String[] parts = forwarded.split(",");
            for (int i = parts.length - 1; i >= 0; i--) {
                String valid = sanitize(parts[i]);
                if (valid != null) {
                    return valid;
                }
            }
        }

        String[] fallbackHeaders = {"X-Real-IP", "Proxy-Client-IP", "WL-Proxy-Client-IP"};
        for (String header : fallbackHeaders) {
            String value = request.getHeader(header);
            String valid = sanitize(value);
            if (valid != null) {
                return valid;
            }
        }

        return remoteAddr;
    }

    private static boolean isTrustedProxy(String ip) {
        try {
            InetAddress address = InetAddress.getByName(ip);
            return address.isLoopbackAddress()
                    || address.isSiteLocalAddress()
                    || address.isLinkLocalAddress();
        } catch (UnknownHostException ex) {
            return false;
        }
    }

    public static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String candidate = raw.trim();
        if (candidate.isEmpty()) {
            return null;
        }

        if (candidate.startsWith("[") && candidate.contains("]")) {
            candidate = candidate.substring(1, candidate.indexOf(']'));
        } else if (candidate.indexOf(':') > 0 && candidate.indexOf(':') == candidate.lastIndexOf(':')
                && candidate.substring(candidate.indexOf(':') + 1).matches("\\d+")) {
            // IPv4 address with an appended port, for example 10.0.0.1:54321.
            candidate = candidate.substring(0, candidate.indexOf(':'));
        }

        int zoneIndex = candidate.indexOf('%');
        if (zoneIndex > 0) {
            candidate = candidate.substring(0, zoneIndex);
        }

        boolean looksIpv4 = IPV4.matcher(candidate).matches();
        boolean looksIpv6 = candidate.contains(":") && IPV6.matcher(candidate).matches();
        if (!looksIpv4 && !looksIpv6) {
            return null;
        }

        try {
            return InetAddress.getByName(candidate).getHostAddress();
        } catch (UnknownHostException ex) {
            return null;
        }
    }
}
