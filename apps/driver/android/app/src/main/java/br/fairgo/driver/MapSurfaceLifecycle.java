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

    // Activity state and attachment may change independently on the Android main thread.
    private boolean attached, activityStarted, activityResumed;

    void attach() { attached = true; reconcile(); }
    void detach() { attached = false; reconcile(); }
    void start() { activityStarted = true; reconcile(); }
    void resume() { activityResumed = true; reconcile(); }
    void pause() { activityResumed = false; reconcile(); }
    void stop() { activityStarted = activityResumed = false; reconcile(); }

    boolean isResumed() { return resumed && !destroyed; }

    private void reconcile() {
        boolean wantStart = !destroyed && attached && activityStarted;
        boolean wantResume = wantStart && activityResumed;
        if (resumed && !wantResume) { resumed = false; onPause.run(); }
        if (started && !wantStart) { started = false; onStop.run(); }
        if (!started && wantStart) { started = true; onStart.run(); }
        if (!resumed && wantResume) { resumed = true; onResume.run(); }
    }

    void destroy() {
        if (destroyed) return;
        destroyed = true;
        reconcile();
        onDestroy.run();
    }
}
