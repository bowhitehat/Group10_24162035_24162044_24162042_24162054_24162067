package vn.edu.course.helloworld;

import java.net.URI;
import java.net.URISyntaxException;

/** Validates invitation links without accepting arbitrary hosts, parameters or encoded paths. */
final class SpaceInviteLink {
    private SpaceInviteLink() { }

    static String tokenFrom(String value) {
        if (value == null) return null;
        String text = value.trim();
        if (text.matches("[A-Za-z0-9_-]{43}")) return text;
        try {
            URI uri = new URI(text);
            if (uri.getUserInfo() != null || uri.getPort() != -1
                    || uri.getRawQuery() != null || uri.getRawFragment() != null) return null;
            String path = uri.getRawPath();
            if ("zolo".equalsIgnoreCase(uri.getScheme()) && "invite".equalsIgnoreCase(uri.getHost())
                    && path != null && path.matches("/[A-Za-z0-9_-]{43}")) return path.substring(1);
            if ("https".equalsIgnoreCase(uri.getScheme()) && "zolo.app".equalsIgnoreCase(uri.getHost())
                    && path != null && path.matches("/invite/[A-Za-z0-9_-]{43}")) return path.substring(8);
        } catch (URISyntaxException ignored) { }
        return null;
    }
}
