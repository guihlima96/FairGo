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
    this.floatingControls = false,
    this.leftControl,
  });

  final ValueChanged<String>? onCamera;
  final DateTime Function()? clock;
  final int Function()? elapsedMs;
  final DriverLocation? locationService;
  final bool floatingControls;
  final Widget? leftControl;

  @override
  State<DriverMap> createState() => _DriverMapState();
}

class _DriverMapState extends State<DriverMap> {
  static const String viewType = 'br.fairgo.driver/map';

  MethodChannel? channel;
  LocationFix? fix;
  bool loadError = false;
  bool locating = false;
  String locationMessage = '';

  Future<void> _locate() async {
    if (locating) return;
    setState(() => locating = true);
    final outcome = await (widget.locationService ?? const DriverLocation())
        .current();
    if (!mounted) return;
    setState(() {
      locating = false;
      switch (outcome) {
        case LocationFix():
          fix = outcome;
          locationMessage = switch (outcome.category) {
            LocationCategory.precise => 'Localização atual obtida.',
            LocationCategory.approximate => 'Localização aproximada obtida.',
            LocationCategory.lowAccuracy =>
              'Localização obtida com baixa precisão.',
            LocationCategory.lastKnown =>
              'Última localização conhecida obtida.',
          };
        case LocationFailure(:final issue):
          locationMessage = switch (issue) {
            LocationIssue.denied =>
              'Permissão negada. Você pode tentar novamente.',
            LocationIssue.blocked =>
              'Permita a localização nas configurações do aplicativo.',
            LocationIssue.disabled =>
              'Ative a localização do aparelho e tente novamente.',
            LocationIssue.timeout =>
              'Tempo esgotado ao obter localização. Tente novamente.',
            LocationIssue.unavailable =>
              'Localização indisponível. Tente novamente.',
          };
      }
    });
    if (outcome is LocationFix) {
      await center();
    }
  }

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
    if (locating) {
      (widget.locationService ?? const DriverLocation()).cancel();
    }
    channel?.setMethodCallHandler(null);
    channel = null;
    super.dispose();
  }

  Widget _buildMapStack(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final buttonBg = dark ? const Color(0xff1c293b) : Colors.white;
    final buttonBorder = dark
        ? const Color(0xff405069)
        : const Color(0xffd0d9e6);
    final buttonFg = dark ? Colors.white : const Color(0xff081d40);
    final now = (widget.clock ?? DateTime.now)();
    final elapsed = (widget.elapsedMs ?? LocationFix.defaultElapsedMs)();
    final hasFreshFix =
        fix != null && !fix!.isExpired(now: now, elapsedMs: elapsed);

    return Stack(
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
            final controller = PlatformViewsService.initExpensiveAndroidView(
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
            top: 12,
            left: 12,
            right: 12,
            child: Material(
              color: dark ? const Color(0xff1c293b) : Colors.white,
              borderRadius: BorderRadius.circular(12),
              elevation: 2,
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
        if (widget.floatingControls) ...[
          if (locationMessage.isNotEmpty)
            Positioned(
              left: 16,
              right: 76,
              bottom: 16,
              child: Align(
                alignment: Alignment.bottomLeft,
                child: Material(
                  color: buttonBg,
                  shape: RoundedRectangleBorder(
                    borderRadius: BorderRadius.circular(14),
                    side: BorderSide(color: buttonBorder),
                  ),
                  elevation: 2,
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 12,
                      vertical: 8,
                    ),
                    child: Row(
                      mainAxisSize: MainAxisSize.min,
                      children: [
                        Flexible(
                          child: Semantics(
                            liveRegion: true,
                            child: Text(
                              locationMessage,
                              style: TextStyle(color: buttonFg, fontSize: 13),
                            ),
                          ),
                        ),
                        if (hasFreshFix) ...[
                          const SizedBox(width: 4),
                          IconButton(
                            tooltip: 'Atualizar localização',
                            visualDensity: VisualDensity.compact,
                            icon: Icon(
                              Icons.refresh,
                              size: 18,
                              color: buttonFg,
                            ),
                            onPressed: locating ? null : _locate,
                          ),
                        ],
                      ],
                    ),
                  ),
                ),
              ),
            )
          else if (widget.leftControl != null)
            Positioned(left: 16, bottom: 16, child: widget.leftControl!),
          Positioned(
            right: 16,
            bottom: 16,
            child: Material(
              color: buttonBg,
              shape: CircleBorder(side: BorderSide(color: buttonBorder)),
              elevation: 3,
              child: IconButton(
                tooltip: hasFreshFix ? 'Recentralizar' : 'Obter localização',
                constraints: const BoxConstraints.tightFor(
                  width: 48,
                  height: 48,
                ),
                icon: Icon(
                  hasFreshFix ? Icons.gps_fixed : Icons.my_location,
                  color: hasFreshFix
                      ? Theme.of(context).colorScheme.primary
                      : buttonFg,
                ),
                onPressed: locating
                    ? null
                    : hasFreshFix
                    ? () => center(recenter: true)
                    : _locate,
              ),
            ),
          ),
        ],
      ],
    );
  }

  @override
  Widget build(BuildContext context) {
    if (widget.floatingControls) {
      return _buildMapStack(context);
    }
    return Column(
      children: [
        Expanded(child: _buildMapStack(context)),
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
}
