package br.fairgo.driver;

import android.content.Context;
import android.content.ComponentCallbacks;
import android.content.res.Configuration;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleEventObserver;
import android.graphics.Color;
import android.view.View;
import java.util.Locale;
import io.flutter.plugin.common.BinaryMessenger;
import io.flutter.plugin.common.MethodChannel;
import io.flutter.plugin.common.StandardMessageCodec;
import io.flutter.plugin.platform.PlatformView;
import io.flutter.plugin.platform.PlatformViewFactory;
import org.maplibre.android.MapLibre;
import org.maplibre.android.camera.CameraPosition;
import org.maplibre.android.camera.CameraUpdateFactory;
import org.maplibre.android.geometry.LatLng;
import org.maplibre.android.maps.MapLibreMap;
import org.maplibre.android.maps.MapView;
import org.maplibre.android.maps.Style;
import org.maplibre.android.style.layers.CircleLayer;
import org.maplibre.android.style.layers.PropertyFactory;
import org.maplibre.android.style.sources.GeoJsonSource;
import org.maplibre.geojson.Feature;
import org.maplibre.geojson.Point;

final class DriverMap extends PlatformViewFactory {
    private final Lifecycle lifecycle;
    private static final String SOURCE_ID = "fairgo-driver-fix-source";
    private static final String LAYER_ID = "fairgo-driver-fix-layer";
    private static final double INITIAL_LAT = -23.19;
    private static final double INITIAL_LON = -45.886;
    private static final double INITIAL_ZOOM = 13.0;

    private final BinaryMessenger messenger;

    DriverMap(BinaryMessenger messenger, Lifecycle lifecycle) {
        super(StandardMessageCodec.INSTANCE);
        this.messenger = messenger;
        this.lifecycle = lifecycle;
    }

    @Override
    public PlatformView create(Context context, int id, Object args) {
        return new NativeMapView(context, messenger, id, lifecycle);
    }

    private static final class NativeMapView implements PlatformView, ComponentCallbacks, View.OnAttachStateChangeListener {
        private final Context application;
        private final MapView mapView;
        private final Lifecycle lifecycle;
        private final LifecycleEventObserver observer;
        private final MapView.OnDidFailLoadingMapListener failureListener;
        private final MapSurfaceLifecycle surface;
        private boolean disposed;
        private boolean failed;
        private int styleRequest;
        private final MethodChannel channel;
        private final MapCameraController camera = new MapCameraController();
        private MapLibreMap mapLibreMap;
        private MapLibreMap.OnCameraMoveStartedListener moveListener;
        private MapLibreMap.OnCameraIdleListener idleListener;
        private Style loadedStyle;

        NativeMapView(Context context, BinaryMessenger messenger, int id, Lifecycle lifecycle) {
            application = context.getApplicationContext();
            MapLibre.getInstance(application);
            mapView = new MapView(context);
            mapView.onCreate(null);
            this.lifecycle = lifecycle;
            surface = new MapSurfaceLifecycle(mapView::onStart, mapView::onResume,
                mapView::onPause, mapView::onStop, mapView::onDestroy);
            mapView.addOnAttachStateChangeListener(this);
            observer = (owner, event) -> {
                switch (event) {
                    case ON_START -> surface.start();
                    case ON_RESUME -> { surface.resume(); flushCamera(); }
                    case ON_PAUSE -> surface.pause();
                    case ON_STOP -> surface.stop();
                    case ON_DESTROY -> dispose();
                    default -> { }
                }
            };

            channel = new MethodChannel(messenger, "br.fairgo.driver/map/" + id);
            channel.setMethodCallHandler((call, result) -> {
                switch (call.method) {
                    case "showFix" -> {
                        Number lat = call.argument("latitude");
                        Number lon = call.argument("longitude");
                        if (!MapCameraController.validCoordinates(lat, lon)) {
                            result.error("position", "Posição indisponível", null);
                            return;
                        }
                        boolean approx = Boolean.TRUE.equals(call.argument("approximate"));
                        boolean recenter = Boolean.TRUE.equals(call.argument("recenter"));
                        camera.onFix(lat.doubleValue(), lon.doubleValue(), approx, recenter);
                        applyPendingFix();
                        result.success(null);
                    }
                    case "styleFailed" -> result.success(failed);
                    case "retryStyle" -> {
                        loadStyle();
                        result.success(null);
                    }
                    default -> result.notImplemented();
                }
            });

            failureListener = error -> {
                if (disposed) return;
                failed = true;
                channel.invokeMethod("onLoadError", null);
            };
            mapView.addOnDidFailLoadingMapListener(failureListener);
            application.registerComponentCallbacks(this);
            lifecycle.addObserver(observer);

            moveListener = reason -> {
                if (!disposed && reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    camera.onUserGesture();
                }
            };
            idleListener = () -> {
                if (disposed || mapLibreMap == null) return;
                CameraPosition pos = mapLibreMap.getCameraPosition();
                if (pos.target != null) {
                    channel.invokeMethod("onCamera", String.format(Locale.US,
                            "%.4f,%.4f,%.2f", pos.target.getLatitude(), pos.target.getLongitude(), pos.zoom));
                }
            };
            mapView.getMapAsync(map -> {
                if (disposed) return;
                mapLibreMap = map;
                map.addOnCameraMoveStartedListener(moveListener);
                map.addOnCameraIdleListener(idleListener);
                map.setCameraPosition(new CameraPosition.Builder()
                        .target(new LatLng(INITIAL_LAT, INITIAL_LON))
                        .zoom(INITIAL_ZOOM)
                        .build());
                idleListener.onCameraIdle();
                loadStyle();
            });
        }

        private void loadStyle() {
            if (disposed || mapLibreMap == null) return;
            loadedStyle = null;
            final int request = ++styleRequest;
            mapLibreMap.setStyle(new Style.Builder().fromUri(CartografiaDriver.ESTILO), style -> {
                if (disposed || request != styleRequest) return;
                failed = false;
                loadedStyle = style;
                ensureFixLayer(style);
                applyPendingFix();
                channel.invokeMethod("onStyleLoaded", null);
            });
        }

        private void ensureFixLayer(Style style) {
            if (style.getSource(SOURCE_ID) == null) {
                style.addSource(new GeoJsonSource(SOURCE_ID));
            }
            if (style.getLayer(LAYER_ID) == null) {
                style.addLayer(new CircleLayer(LAYER_ID, SOURCE_ID).withProperties(
                        PropertyFactory.circleRadius(8f),
                        PropertyFactory.circleColor(Color.parseColor("#1854df")),
                        PropertyFactory.circleStrokeWidth(3f),
                        PropertyFactory.circleStrokeColor(Color.WHITE)));
            }
        }

        private void applyPendingFix() {
            if (disposed || !camera.hasFix() || mapLibreMap == null) return;
            if (loadedStyle != null) {
                GeoJsonSource source = loadedStyle.getSourceAs(SOURCE_ID);
                if (source != null) {
                    source.setGeoJson(Feature.fromGeometry(
                            Point.fromLngLat(camera.longitude(), camera.latitude())));
                }
            }
            flushCamera();
        }

        private void flushCamera() {
            if (disposed || mapLibreMap == null) return;
            camera.flush(surface.isResumed(), new MapCameraController.CameraDriver() {
                @Override public void move(double lat, double lon, double zoom) {
                    if (disposed || mapLibreMap == null) return;
                    mapLibreMap.moveCamera(CameraUpdateFactory.newLatLngZoom(new LatLng(lat, lon), zoom));
                }

                @Override public void animate(double lat, double lon, double zoom, int generation) {
                    if (disposed || mapLibreMap == null) return;
                    mapLibreMap.animateCamera(
                            CameraUpdateFactory.newLatLngZoom(new LatLng(lat, lon), zoom),
                            new MapLibreMap.CancelableCallback() {
                                @Override public void onFinish() {
                                    if (!disposed) camera.onAnimationFinished(generation);
                                }

                                @Override public void onCancel() {
                                    if (!disposed) camera.onAnimationCancelled(generation);
                                }
                            });
                }
            });
        }

        @Override public void onViewAttachedToWindow(View view) { surface.attach(); flushCamera(); }
        @Override public void onViewDetachedFromWindow(View view) { surface.detach(); }

        @Override public void onLowMemory() {
            if (!disposed) mapView.onLowMemory();
        }

        @Override public void onConfigurationChanged(Configuration config) {
            // O MapView recebe a configuração como View da Activity.
        }

        @Override
        public View getView() {
            return mapView;
        }

        @Override
        public void dispose() {
            if (disposed) return;
            disposed = true;
            camera.dispose();
            mapView.removeOnAttachStateChangeListener(this);
            lifecycle.removeObserver(observer);
            application.unregisterComponentCallbacks(this);
            mapView.removeOnDidFailLoadingMapListener(failureListener);
            if (mapLibreMap != null) {
                if (moveListener != null) mapLibreMap.removeOnCameraMoveStartedListener(moveListener);
                if (idleListener != null) mapLibreMap.removeOnCameraIdleListener(idleListener);
            }
            channel.setMethodCallHandler(null);
            loadedStyle = null;
            mapLibreMap = null;
            surface.destroy();
        }
    }
}
