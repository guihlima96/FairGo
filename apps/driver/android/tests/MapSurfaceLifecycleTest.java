package br.fairgo.driver;

import java.util.ArrayList;
import java.util.List;

class MapSurfaceLifecycleTest {
    public static void main(String[] args) {
        var events = new ArrayList<String>();
        var surface = new MapSurfaceLifecycle(() -> events.add("start"), () -> events.add("resume"),
            () -> events.add("pause"), () -> events.add("stop"), () -> events.add("destroy"));
        surface.start();
        surface.resume();
        surface.pause();
        surface.stop();
        surface.start();
        surface.resume();
        surface.destroy();
        surface.stop();
        surface.destroy();
        surface.start();
        if (!events.equals(List.of("start","resume","pause","stop","start","resume","pause","stop","destroy"))) {
            throw new AssertionError(events);
        }
    }
}
