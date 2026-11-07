package vn.edu.course.helloworld;

final class ProfileFormatter {

    private ProfileFormatter() {
    }

    static String initials(String name) {
        String clean = name == null ? "" : name.trim();
        if (clean.isEmpty()) {
            return "Z";
        }
        String[] parts = clean.split("\\s+");
        if (parts.length == 1) {
            return parts[0].substring(0, Math.min(2, parts[0].length())).toUpperCase();
        }
        return (parts[0].substring(0, 1)
                + parts[parts.length - 1].substring(0, 1)).toUpperCase();
    }
}
