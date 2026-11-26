package vn.edu.course.helloworld;

import org.json.JSONObject;
import java.util.Locale;

/** Palette defaults and readable foreground colors, independent of Android views. */
final class RoleAppearance {
    private RoleAppearance() {}
    static boolean valid(String value) { return value != null && value.matches("#[0-9a-fA-F]{6}"); }
    static String defaultColor(String name) {
        if ("Owner".equals(name)) return "#D97706";
        if ("Admin".equals(name)) return "#7C3AED";
        if ("Member".equals(name)) return "#64748B";
        return "#5865F2";
    }
    static String background(JSONObject role) {
        String value = role == null ? "" : role.optString("colorHex", "");
        return valid(value) ? value.toUpperCase(Locale.ROOT)
                : defaultColor(role == null ? "Member" : role.optString("name"));
    }
    static String foreground(String color) {
        String safe = valid(color) ? color : "#5865F2";
        int rgb = Integer.parseInt(safe.substring(1), 16);
        double luminance = 0.2126 * linear((rgb >> 16) & 255)
                + 0.7152 * linear((rgb >> 8) & 255) + 0.0722 * linear(rgb & 255);
        return (1.05 / (luminance + 0.05)) >= ((luminance + 0.05) / 0.05) ? "#FFFFFF" : "#000000";
    }
    private static double linear(int channel) {
        double s = channel / 255.0;
        return s <= 0.04045 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }
}
