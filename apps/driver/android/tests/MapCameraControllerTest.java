package br.fairgo.driver;

import java.util.ArrayList;
import java.util.List;

class MapCameraControllerTest {
    static void check(boolean value) {
        if (!value) throw new AssertionError();
    }

    public static void main(String[] args) {
        // 1. Coordinate validation.
        check(!MapCameraController.validCoordinates(null, 0.0));
        check(!MapCameraController.validCoordinates(0.0, null));
        check(!MapCameraController.validCoordinates(Double.NaN, 0.0));
        check(!MapCameraController.validCoordinates(0.0, Double.POSITIVE_INFINITY));
        check(!MapCameraController.validCoordinates(90.001, 0.0));
        check(!MapCameraController.validCoordinates(-90.001, 0.0));
        check(!MapCameraController.validCoordinates(0.0, 180.001));
        check(!MapCameraController.validCoordinates(0.0, -180.001));
        check(MapCameraController.validCoordinates(-90.0, 180.0));
        check(MapCameraController.validCoordinates(-23.19, -45.886));

        var ops = new ArrayList<String>();
        var gens = new ArrayList<Integer>();
        MapCameraController.CameraDriver driver = new MapCameraController.CameraDriver() {
            @Override public void move(double lat, double lon, double zoom) {
                ops.add("move:" + lat + "," + lon + "," + zoom);
            }

            @Override public void animate(double lat, double lon, double zoom, int generation) {
                ops.add("animate:" + lat + "," + lon + "," + zoom);
                gens.add(generation);
            }
        };

        // 2. Initial valid fix waits until surface is resumed, then uses moveCamera (zoom 16).
        var ctrl = new MapCameraController();
        ctrl.onFix(-23.19, -45.886, false, false);
        ctrl.flush(false, driver);
        check(ops.isEmpty());
        ctrl.flush(true, driver);
        check(ops.equals(List.of("move:-23.19,-45.886,16.0")));
        check(ctrl.hasInitialCamera());
        check(ctrl.pendingMode() == MapCameraController.Mode.NONE);

        // 3. Approximate initial fix uses zoom 13.
        var approxCtrl = new MapCameraController();
        approxCtrl.onFix(-23.19, -45.886, true, false);
        approxCtrl.flush(true, driver);
        check(ops.get(ops.size() - 1).equals("move:-23.19,-45.886,13.0"));

        // 4. Manual gesture preserves driver position across subsequent non-recenter fixes and resume.
        ctrl.onUserGesture();
        check(ctrl.userMoved());
        ctrl.onFix(-23.20, -45.89, false, false);
        ctrl.flush(true, driver);
        check(ops.size() == 2);

        // 5. Successive flush() calls while animating do NOT restart the animation (REV77-01).
        ctrl.onFix(-23.21, -45.90, true, true);
        check(!ctrl.userMoved());
        ctrl.flush(true, driver);
        check(ctrl.isAnimating());
        check(ctrl.pendingMode() == MapCameraController.Mode.NONE);
        ctrl.flush(true, driver);
        ctrl.flush(true, driver);
        check(ops.size() == 3);
        check(ops.get(2).equals("animate:-23.21,-45.9,13.0"));

        // 6. Pause/detach interruption preserves pending recenter and retries once on resume.
        int interruptedGen = gens.get(0);
        ctrl.onAnimationCancelled(interruptedGen);
        check(!ctrl.isAnimating());
        check(ctrl.pendingMode() == MapCameraController.Mode.ANIMATE);
        ctrl.flush(true, driver);
        check(ops.size() == 4);
        check(ctrl.isAnimating());
        int retryGen = gens.get(1);
        ctrl.onAnimationFinished(retryGen);
        check(!ctrl.isAnimating());
        check(ctrl.pendingMode() == MapCameraController.Mode.NONE);

        // 7. Consecutive recenters & out-of-order callbacks (REV77-02).
        ctrl.onFix(-23.22, -45.91, false, true);
        ctrl.flush(true, driver);
        int firstConsecutiveGen = gens.get(2);
        // Newer recenter arrives before first finishes; old callbacks must NOT clobber newer request.
        ctrl.onFix(-23.23, -45.92, false, true);
        check(!ctrl.isAnimating());
        check(ctrl.pendingMode() == MapCameraController.Mode.ANIMATE);
        ctrl.onAnimationFinished(firstConsecutiveGen);
        ctrl.onAnimationCancelled(firstConsecutiveGen);
        check(ctrl.pendingMode() == MapCameraController.Mode.ANIMATE);
        ctrl.flush(true, driver);
        int secondConsecutiveGen = gens.get(3);
        check(ops.get(ops.size() - 1).equals("animate:-23.23,-45.92,16.0"));
        ctrl.onAnimationFinished(secondConsecutiveGen);
        check(!ctrl.isAnimating());
        check(ctrl.pendingMode() == MapCameraController.Mode.NONE);

        // 8. Animation interrupted by user gesture does not retry.
        ctrl.onFix(-23.24, -45.93, false, true);
        ctrl.flush(true, driver);
        int gestureGen = gens.get(4);
        ctrl.onUserGesture();
        ctrl.onAnimationCancelled(gestureGen);
        check(!ctrl.isAnimating());
        check(ctrl.pendingMode() == MapCameraController.Mode.NONE);
        ctrl.flush(true, driver);
        check(ops.size() == 7);

        // 9. Dispose ignores late callbacks and subsequent fixes.
        ctrl.onFix(-23.25, -45.94, false, true);
        ctrl.dispose();
        check(ctrl.isDisposed());
        ctrl.flush(true, driver);
        ctrl.onAnimationFinished(retryGen);
        ctrl.onAnimationCancelled(retryGen);
        ctrl.onUserGesture();
        ctrl.onFix(-23.26, -45.95, false, true);
        check(ops.size() == 7);

        System.out.println("MapCameraControllerTest passed");
    }
}
