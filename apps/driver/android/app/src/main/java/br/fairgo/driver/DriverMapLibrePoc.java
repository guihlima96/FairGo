package br.fairgo.driver;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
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

/**
 * PoC isolada (MAP-001.1) do MapLibre Native Android SDK via PlatformView.
 * Ativada somente quando FAIRGO_MAP_POC=maplibre; preserva o Leaflet padrão.
 */
final class DriverMapLibrePoc extends PlatformViewFactory {
    private static final String STYLE_URL = "https://tiles.openfreemap.org/styles/liberty";
    private static final String SOURCE_ID = "fairgo-driver-fix-source";
    private static final String LAYER_ID = "fairgo-driver-fix-layer";
    private static final double INITIAL_LAT = -23.19;
    private static final double INITIAL_LON = -45.886;
    private static final double INITIAL_ZOOM = 13.0;

    private final BinaryMessenger messenger;

    DriverMapLibrePoc(BinaryMessenger messenger) {
        super(StandardMessageCodec.INSTANCE);
        this.messenger = messenger;
    }

    @Override
    public PlatformView create(Context context, int id, Object args) {
        return new NativeMapView(context, messenger, id);
    }

    private static final class NativeMapView implements PlatformView {
        private final MapView mapView;
        private final MethodChannel channel;
        private MapLibreMap mapLibreMap;
        private Style loadedStyle;
        private double pendingLat;
        private double pendingLon;
        private boolean pendingApprox;
        private boolean hasPendingFix;

        NativeMapView(Context context, BinaryMessenger messenger, int id) {
            MapLibre.getInstance(context.getApplicationContext());
            mapView = new MapView(context);
            mapView.onCreate(null);
            mapView.onStart();
            mapView.onResume();

            channel = new MethodChannel(messenger, "br.fairgo.driver/map_poc_maplibre/" + id);
            channel.setMethodCallHandler((call, result) -> {
                switch (call.method) {
                    case "showFix" -> {
                        Number lat = call.argument("latitude");
                        Number lon = call.argument("longitude");
                        if (lat == null || lon == null
                                || !Double.isFinite(lat.doubleValue())
                                || !Double.isFinite(lon.doubleValue())) {
                            result.error("position", "Posição indisponível", null);
                            return;
                        }
                        pendingLat = lat.doubleValue();
                        pendingLon = lon.doubleValue();
                        pendingApprox = Boolean.TRUE.equals(call.argument("approximate"));
                        hasPendingFix = true;
                        applyPendingFix();
                        result.success(null);
                    }
                    case "retryStyle" -> {
                        loadStyle();
                        result.success(null);
                    }
                    default -> result.notImplemented();
                }
            });

            mapView.addOnDidFailLoadingMapListener(error ->
                    channel.invokeMethod("onLoadError", error));

            mapView.getMapAsync(map -> {
                mapLibreMap = map;
                map.setCameraPosition(new CameraPosition.Builder()
                        .target(new LatLng(INITIAL_LAT, INITIAL_LON))
                        .zoom(INITIAL_ZOOM)
                        .build());
                loadStyle();
            });
        }

        private void loadStyle() {
            if (mapLibreMap == null) return;
            mapLibreMap.setStyle(new Style.Builder().fromUri(STYLE_URL), style -> {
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
            if (!hasPendingFix || mapLibreMap == null) return;
            if (loadedStyle != null) {
                GeoJsonSource source = loadedStyle.getSourceAs(SOURCE_ID);
                if (source != null) {
                    source.setGeoJson(Feature.fromGeometry(Point.fromLngLat(pendingLon, pendingLat)));
                }
            }
            mapLibreMap.animateCamera(CameraUpdateFactory.newLatLngZoom(
                    new LatLng(pendingLat, pendingLon), pendingApprox ? 13.0 : 16.0));
        }

        @Override
        public View getView() {
            return mapView;
        }

        @Override
        public void dispose() {
            channel.setMethodCallHandler(null);
            loadedStyle = null;
            mapLibreMap = null;
            mapView.onPause();
            mapView.onStop();
            mapView.onDestroy();
        }
    }
}
