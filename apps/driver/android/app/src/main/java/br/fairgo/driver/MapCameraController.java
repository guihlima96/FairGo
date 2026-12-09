package br.fairgo.driver;

/**
 * Coordinates initial positioning, explicit recentering, manual gestures,
 * in-flight animations, and disposal without retaining or mixing callbacks.
 */
final class MapCameraController {
    enum Mode { NONE, MOVE, ANIMATE }

    interface CameraDriver {
        void move(double lat, double lon, double zoom);
        void animate(double lat, double lon, double zoom, int generation);
    }

    static boolean validCoordinates(Number lat, Number lon) {
        if (lat == null || lon == null) return false;
        double la = lat.doubleValue();
        double lo = lon.doubleValue();
        return Double.isFinite(la) && Double.isFinite(lo)
                && la >= -90.0 && la <= 90.0
                && lo >= -180.0 && lo <= 180.0;
    }

    private double lat, lon;
    private boolean approximate;
    private boolean hasFix;
    private boolean hasInitialCamera;
    private boolean userMoved;
    private boolean animating;
    private boolean disposed;
    private Mode pending = Mode.NONE;
    private int generation;

    void onFix(double latitude, double longitude, boolean approx, boolean recenter) {
        if (disposed) return;
        lat = latitude;
        lon = longitude;
        approximate = approx;
        hasFix = true;
        if (recenter) {
            userMoved = false;
            animating = false;
            pending = Mode.ANIMATE;
            generation++;
        } else if (!userMoved && !hasInitialCamera) {
            pending = Mode.MOVE;
        }
    }

    void onUserGesture() {
        if (disposed) return;
        userMoved = true;
        animating = false;
        pending = Mode.NONE;
        generation++;
    }

    void flush(boolean canMove, CameraDriver driver) {
        if (disposed || !canMove || !hasFix || pending == Mode.NONE || animating) return;
        double zoom = approximate ? 13.0 : 16.0;
        if (pending == Mode.MOVE) {
            pending = Mode.NONE;
            hasInitialCamera = true;
            generation++;
            driver.move(lat, lon, zoom);
        } else if (pending == Mode.ANIMATE) {
            pending = Mode.NONE;
            animating = true;
            int gen = ++generation;
            driver.animate(lat, lon, zoom, gen);
        }
    }

    void onAnimationFinished(int gen) {
        if (disposed || gen != generation) return;
        animating = false;
        hasInitialCamera = true;
    }

    void onAnimationCancelled(int gen) {
        if (disposed || gen != generation) return;
        animating = false;
        if (!userMoved && pending == Mode.NONE) {
            // Interrupted by pause/detach (not user gesture or newer request): retry on resume.
            pending = Mode.ANIMATE;
        }
    }

    void dispose() {
        if (disposed) return;
        disposed = true;
        animating = false;
        pending = Mode.NONE;
        generation++;
    }

    boolean hasFix() { return hasFix; }
    double latitude() { return lat; }
    double longitude() { return lon; }
    Mode pendingMode() { return pending; }
    boolean isAnimating() { return animating; }
    boolean userMoved() { return userMoved; }
    boolean hasInitialCamera() { return hasInitialCamera; }
    boolean isDisposed() { return disposed; }
}
