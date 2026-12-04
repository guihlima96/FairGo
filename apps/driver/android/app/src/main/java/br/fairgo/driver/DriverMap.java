package br.fairgo.driver;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import io.flutter.plugin.common.BinaryMessenger;
import io.flutter.plugin.common.MethodChannel;
import io.flutter.plugin.common.StandardMessageCodec;
import io.flutter.plugin.platform.PlatformView;
import io.flutter.plugin.platform.PlatformViewFactory;
import java.io.IOException;

final class DriverMap extends PlatformViewFactory {
    private final BinaryMessenger messenger;
    DriverMap(BinaryMessenger messenger) {
        super(StandardMessageCodec.INSTANCE);
        this.messenger = messenger;
    }

    @Override public PlatformView create(Context context, int id, Object args) {
        return new MapView(context, messenger, id);
    }

    private static final class MapView implements PlatformView {
        private static final String ORIGIN = "https://appassets.androidplatform.net/";
        private final WebView web;
        private final MethodChannel channel;
        private String pending;
        private boolean ready;

        MapView(Context context, BinaryMessenger messenger, int id) {
            web = new WebView(context);
            var settings = web.getSettings();
            settings.setJavaScriptEnabled(true);
            settings.setAllowFileAccess(false);
            settings.setAllowContentAccess(false);
            settings.setGeolocationEnabled(false);
            settings.setUserAgentString(settings.getUserAgentString() + " FairGoDriver/1.0 (+https://github.com/guihlima96/FairGo)");
            web.setWebViewClient(new WebViewClient() {
                @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                    Uri uri = request.getUrl();
                    if ("https".equals(uri.getScheme()) && "tile.openstreetmap.org".equals(uri.getHost())) return null;
                    String path = uri.getPath();
                    if (uri.toString().startsWith(ORIGIN) && path != null &&
                        path.matches("/(index\\.html|leaflet\\.js|map\\.js|leaflet\\.css|map\\.css)")) {
                        try {
                            String mime = path.endsWith(".js") ? "application/javascript" :
                                path.endsWith(".css") ? "text/css" : "text/html";
                            return new WebResourceResponse(mime,"UTF-8",context.getAssets().open("map" + path));
                        } catch (IOException ignored) {}
                    }
                    return new WebResourceResponse("text/plain","UTF-8",null);
                }
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    if ("https://www.openstreetmap.org/copyright".equals(request.getUrl().toString())) {
                        try { context.startActivity(new Intent(Intent.ACTION_VIEW,request.getUrl())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); }
                        catch (android.content.ActivityNotFoundException ignored) {}
                    }
                    return true;
                }
                @Override public void onPageFinished(WebView view, String url) {
                    ready = true;
                    flush();
                }
            });
            channel = new MethodChannel(messenger,"br.fairgo.driver/map/" + id);
            channel.setMethodCallHandler((call,result) -> {
                if (!"showFix".equals(call.method)) { result.notImplemented(); return; }
                Number lat = call.argument("latitude"), lon = call.argument("longitude");
                if (lat == null || lon == null || !Double.isFinite(lat.doubleValue()) || !Double.isFinite(lon.doubleValue())) {
                    result.error("position","Posição indisponível",null); return;
                }
                pending = "window.showFix && window.showFix(" + lat.doubleValue() + "," + lon.doubleValue()
                    + "," + Boolean.TRUE.equals(call.argument("approximate")) + ")";
                flush();
                result.success(null);
            });
            web.loadUrl(ORIGIN + "index.html");
        }

        private void flush() {
            if (ready && pending != null) {
                web.evaluateJavascript(pending,null);
                pending = null;
            }
        }
        @Override public View getView() { return web; }
        @Override public void dispose() {
            channel.setMethodCallHandler(null);
            pending = null;
            web.stopLoading();
            web.destroy();
        }
    }
}
