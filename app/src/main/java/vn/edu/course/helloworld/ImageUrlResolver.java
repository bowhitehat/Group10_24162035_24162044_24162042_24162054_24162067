package vn.edu.course.helloworld;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import java.util.regex.Pattern;

/** Resolves uploaded images against the backend reachable by this device. */
final class ImageUrlResolver {
    private static final Pattern PROFILE_UPLOAD = Pattern.compile(
            "/uploads/[0-9]+-(?:avatar|cover)-[0-9a-fA-F-]{36}\\.(?:jpg|png|webp)");

    private ImageUrlResolver() { }

    static String resolve(String value, String apiBaseUrl) {
        if (value == null || value.trim().isEmpty()) return null;
        try {
            URI image = new URI(value.trim());
            URI api = new URI(apiBaseUrl);
            if (!isHttp(api)) return null;
            if (image.getRawAuthority() == null && !image.isAbsolute()
                    && image.getRawPath().startsWith("/uploads/")) {
                return api.resolve(image).toString();
            }
            if (!isHttp(image)) return null;
            // Older profile URLs contain the emulator or a previous LAN address.
            // Only rewrite Zolo-generated uploads; preserve external image hosts.
            if (isLocalHost(image.getHost()) && PROFILE_UPLOAD.matcher(image.getRawPath()).matches()) {
                return api.resolve(image.getRawPath()
                        + (image.getRawQuery() == null ? "" : "?" + image.getRawQuery())).toString();
            }
            return image.toString();
        } catch (URISyntaxException | IllegalArgumentException error) {
            return null;
        }
    }

    private static boolean isHttp(URI uri) {
        return uri.getHost() != null && ("http".equalsIgnoreCase(uri.getScheme())
                || "https".equalsIgnoreCase(uri.getScheme()));
    }

    static boolean isAuthenticatedProfile(String value, String apiBaseUrl) {
        try {
            URI image = new URI(value);
            URI api = new URI(apiBaseUrl);
            return isHttp(image) && isHttp(api) && image.getRawUserInfo() == null
                    && image.getScheme().equalsIgnoreCase(api.getScheme())
                    && image.getHost().equalsIgnoreCase(api.getHost())
                    && effectivePort(image) == effectivePort(api)
                    && PROFILE_UPLOAD.matcher(image.getRawPath()).matches();
        } catch (URISyntaxException | IllegalArgumentException | NullPointerException error) {
            return false;
        }
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : ("https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80);
    }

    private static boolean isLocalHost(String host) {
        String lower = host.toLowerCase(Locale.ROOT);
        if (lower.equals("localhost") || lower.equals("[::1]")) return true;
        String[] parts = lower.split("\\.");
        if (parts.length != 4) return false;
        try {
            int first = Integer.parseInt(parts[0]);
            int second = Integer.parseInt(parts[1]);
            return first == 127 || first == 10 || (first == 192 && second == 168)
                    || (first == 172 && second >= 16 && second <= 31);
        } catch (NumberFormatException error) {
            return false;
        }
    }
}
