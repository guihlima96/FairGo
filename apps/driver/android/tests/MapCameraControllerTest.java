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

        // 5. Explicit recenter uses animateCamera and retries if interrupted by pause/detach.
        ctrl.onFix(-23.21, -45.90, true, true);
        check(!ctrl.userMoved());
        ctrl.flush(true, driver);
        check(ops.size() == 3);
        check(ops.get(2).equals("animate:-23.21,-45.9,13.0"));
        int interruptedGen = gens.get(0);
        ctrl.onAnimationCancelled(interruptedGen);
        check(ctrl.pendingMode() == MapCameraController.Mode.ANIMATE);

        // Resume retries the interrupted recenter animation and completes it.
        ctrl.flush(true, driver);
        check(ops.size() == 4);
        int retryGen = gens.get(1);
        ctrl.onAnimationFinished(retryGen);
        check(ctrl.pendingMode() == MapCameraController.Mode.NONE);

        // 6. Animation interrupted by user gesture does not retry.
        ctrl.onFix(-23.22, -45.91, false, true);
        ctrl.flush(true, driver);
        int gestureGen = gens.get(2);
        ctrl.onUserGesture();
        ctrl.onAnimationCancelled(gestureGen);
        check(ctrl.pendingMode() == MapCameraController.Mode.NONE);
        ctrl.flush(true, driver);
        check(ops.size() == 5);

        // 7. Dispose ignores late callbacks and subsequent fixes.
        ctrl.onFix(-23.23, -45.92, false, true);
        ctrl.dispose();
        check(ctrl.isDisposed());
        ctrl.flush(true, driver);
        ctrl.onAnimationFinished(retryGen);
        ctrl.onAnimationCancelled(retryGen);
        ctrl.onUserGesture();
        ctrl.onFix(-23.24, -45.93, false, true);
        check(ops.size() == 5);

        System.out.println("MapCameraControllerTest passed");
    }
}
