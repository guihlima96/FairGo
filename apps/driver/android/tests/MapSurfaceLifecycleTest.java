package br.fairgo.driver;

import java.util.ArrayList;
import java.util.List;

class MapSurfaceLifecycleTest {
    public static void main(String[] args) {
        var events = new ArrayList<String>();
        var surface = new MapSurfaceLifecycle(() -> events.add("start"), () -> events.add("resume"),
            () -> events.add("pause"), () -> events.add("stop"), () -> events.add("destroy"));
        surface.attach();
        surface.start();
        surface.resume();
        surface.pause();
        surface.stop();
        surface.start();
        surface.resume();
        for (int i = 0; i < 50; i++) {
            surface.detach();
            surface.detach();
            surface.attach();
            if (!surface.isResumed()) throw new AssertionError("resume after attach");
        }
        surface.destroy();
        surface.stop();
        surface.destroy();
        surface.start();
        var expected = new ArrayList<>(List.of("start","resume","pause","stop","start","resume"));
        for (int i = 0; i < 50; i++) expected.addAll(List.of("pause","stop","start","resume"));
        expected.addAll(List.of("pause","stop","destroy"));
        surface.attach();
        surface.resume();
        if (surface.isResumed() || !events.equals(expected)) {
            throw new AssertionError(events);
        }
    }
}
