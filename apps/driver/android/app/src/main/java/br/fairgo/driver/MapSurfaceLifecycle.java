package br.fairgo.driver;

/** A tela Flutter pode descartar o mapa enquanto a Activity ainda está em primeiro plano. */
final class MapSurfaceLifecycle {
    private final Runnable onStart, onResume, onPause, onStop, onDestroy;
    private boolean started, resumed, destroyed;

    MapSurfaceLifecycle(Runnable onStart, Runnable onResume, Runnable onPause,
                        Runnable onStop, Runnable onDestroy) {
        this.onStart = onStart;
        this.onResume = onResume;
        this.onPause = onPause;
        this.onStop = onStop;
        this.onDestroy = onDestroy;
    }

    void start() {
        if (started || destroyed) return;
        onStart.run();
        started = true;
    }

    void resume() {
        if (!started || resumed || destroyed) return;
        onResume.run();
        resumed = true;
    }

    void pause() {
        if (!resumed) return;
        onPause.run();
        resumed = false;
    }

    void stop() {
        if (!started) return;
        pause();
        onStop.run();
        started = false;
    }

    void destroy() {
        if (destroyed) return;
        stop();
        onDestroy.run();
        destroyed = true;
    }
}
