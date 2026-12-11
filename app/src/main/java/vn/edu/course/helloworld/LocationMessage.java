package vn.edu.course.helloworld;

import java.util.Locale;

final class LocationMessage {
    private LocationMessage() {}

    static String mapLink(double latitude, double longitude) {
        if (!Double.isFinite(latitude) || !Double.isFinite(longitude)
                || latitude < -90 || latitude > 90 || longitude < -180 || longitude > 180) {
            throw new IllegalArgumentException("Invalid coordinates");
        }
        return String.format(Locale.US, "https://www.google.com/maps?q=%.6f,%.6f", latitude, longitude);
    }
}
