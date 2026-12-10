import 'package:flutter/rendering.dart' show PlatformViewHitTestBehavior;
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/driver_location.dart';
import 'location_panel.dart';

class DriverMap extends StatefulWidget {
  const DriverMap({
    super.key,
    this.onCamera,
    this.clock,
    this.elapsedMs,
    this.locationService,
  });

  final ValueChanged<String>? onCamera;
  final DateTime Function()? clock;
  final int Function()? elapsedMs;
  final DriverLocation? locationService;

  @override
  State<DriverMap> createState() => _DriverMapState();
}

class _DriverMapState extends State<DriverMap> {
  static const String viewType = 'br.fairgo.driver/map';

  MethodChannel? channel;
  LocationFix? fix;
  bool loadError = false;

  Future<void> center({bool recenter = false}) async {
    final position = fix;
    if (position == null) return;
    final now = (widget.clock ?? DateTime.now)();
    final elapsed = (widget.elapsedMs ?? LocationFix.defaultElapsedMs)();
    if (position.isExpired(now: now, elapsedMs: elapsed)) {
      if (mounted) {
        setState(() => fix = null);
        if (recenter) {
          ScaffoldMessenger.of(context).showSnackBar(
            const SnackBar(
              content: Text('Localização expirada. Consulte novamente.'),
            ),
          );
        }
      }
      return;
    }
    try {
      await channel?.invokeMethod<void>('showFix', {
        'latitude': position.latitude,
        'longitude': position.longitude,
        'approximate': position.approximate,
        'recenter': recenter,
      });
    } on MissingPluginException {
      // The engine detached the native view while the request was pending.
    } on PlatformException {
      if (mounted) {
        ScaffoldMessenger.of(context).showSnackBar(
          const SnackBar(content: Text('Não foi possível centralizar o mapa.')),
        );
      }
    }
  }

  Future<void> retryStyle() async {
    setState(() => loadError = false);
    try {
      await channel?.invokeMethod<void>('retryStyle');
    } on MissingPluginException {
      // The view was disposed before retry reached Android.
    }
  }

  Future<void> readStyleStatus(MethodChannel current) async {
    try {
      final failed = await current.invokeMethod<bool>('styleFailed');
      if (mounted && channel == current && failed == true) {
        setState(() => loadError = true);
      }
    } on MissingPluginException {
      // A plataforma pode ter descartado a superfície durante a consulta.
    }
  }

  void connect(int id) {
    if (!mounted) return;
    channel?.setMethodCallHandler(null);
    final current = MethodChannel('$viewType/$id');
    channel = current;
    current.setMethodCallHandler((call) async {
      if (!mounted || channel != current) return;
      if (call.method == 'onLoadError') {
        setState(() => loadError = true);
      } else if (call.method == 'onStyleLoaded') {
        setState(() => loadError = false);
      } else if (call.method == 'onCamera' && call.arguments is String) {
        widget.onCamera?.call(call.arguments as String);
      }
    });
    readStyleStatus(current);
    center();
  }

  @override
  void dispose() {
    channel?.setMethodCallHandler(null);
    channel = null;
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Column(
    children: [
      Expanded(
        child: Stack(
          children: [
            PlatformViewLink(
              viewType: viewType,
              // Hybrid Composition without a scrollable ancestor: empty recognizers let Android
              // MapView handle pan/zoom directly while Stack overlays above keep hit-testing.
              surfaceFactory: (context, controller) => AndroidViewSurface(
                controller: controller as AndroidViewController,
                hitTestBehavior: PlatformViewHitTestBehavior.opaque,
                gestureRecognizers: const {},
              ),
              onCreatePlatformView: (params) {
                // Keep MapLibre's SurfaceView in the Activity hierarchy on API 29.
                final controller =
                    PlatformViewsService.initExpensiveAndroidView(
                      id: params.id,
                      viewType: params.viewType,
                      layoutDirection: Directionality.of(context),
                      onFocus: () => params.onFocusChanged(true),
                    );
                controller.addOnPlatformViewCreatedListener(
                  params.onPlatformViewCreated,
                );
                controller.addOnPlatformViewCreatedListener(connect);
                controller.create();
                return controller;
              },
            ),
            if (loadError)
              Positioned(
                bottom: 12,
                left: 12,
                right: 12,
                child: Material(
                  color: const Color(0xff2a2d31),
                  borderRadius: BorderRadius.circular(12),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 8,
                    ),
                    child: Row(
                      children: [
                        const Expanded(
                          child: Text(
                            'Não foi possível carregar o estilo vetorial.',
                          ),
                        ),
                        TextButton(
                          onPressed: retryStyle,
                          child: const Text('Tentar novamente'),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
          ],
        ),
      ),
      Row(
        mainAxisAlignment: MainAxisAlignment.center,
        children: [
          Flexible(
            child: LocationPanel(
              service: widget.locationService ?? const DriverLocation(),
              onFix: (position) {
                setState(() => fix = position);
                center();
              },
            ),
          ),
          if (fix != null)
            IconButton(
              tooltip: 'Recentralizar',
              onPressed: () => center(recenter: true),
              icon: const Icon(Icons.center_focus_strong),
            ),
        ],
      ),
    ],
  );
}
