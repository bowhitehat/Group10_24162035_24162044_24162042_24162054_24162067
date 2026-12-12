package vn.edu.course.helloworld;

/** Window width, never device size or orientation. Shared by Views and tests. */
final class AdaptiveWindow {
    enum Width { COMPACT, MEDIUM, EXPANDED }
    private AdaptiveWindow() { }
    static Width classify(float availableDp) {
        return availableDp < 600 ? Width.COMPACT : availableDp < 840 ? Width.MEDIUM : Width.EXPANDED;
    }
    static int columnWidth(int availablePx, float density, int maxDp) {
        return classify(availablePx / density) == Width.COMPACT
                ? availablePx : Math.min(availablePx, Math.round(maxDp * density));
    }
}
