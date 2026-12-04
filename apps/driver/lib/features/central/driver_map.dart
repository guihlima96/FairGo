import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/driver_location.dart';
import 'location_panel.dart';

class DriverMap extends StatefulWidget {
  const DriverMap({super.key});

  @override
  State<DriverMap> createState() => _DriverMapState();
}

class _DriverMapState extends State<DriverMap> {
  static const String viewType = 'br.fairgo.driver/map';

  MethodChannel? channel;
  LocationFix? fix;
  bool loadError = false;

  Future<void> center() async {
    final position = fix;
    if (position == null) return;
    try {
      await channel?.invokeMethod<void>('showFix', {
        'latitude': position.latitude,
        'longitude': position.longitude,
        'approximate': position.approximate,
      });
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
    await channel?.invokeMethod<void>('retryStyle');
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
            AndroidView(
              viewType: viewType,
              onPlatformViewCreated: (id) {
                channel?.setMethodCallHandler(null);
                channel = MethodChannel('$viewType/$id');
                channel?.setMethodCallHandler((call) async {
                  if (!mounted) return;
                  if (call.method == 'onLoadError') {
                    setState(() => loadError = true);
                  } else if (call.method == 'onStyleLoaded') {
                    setState(() => loadError = false);
                  }
                });
                readStyleStatus(channel!);
                center();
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
              onFix: (position) {
                setState(() => fix = position);
                readStyleStatus(channel!);
                center();
              },
            ),
          ),
          if (fix != null)
            IconButton(
              tooltip: 'Recentralizar',
              onPressed: center,
              icon: const Icon(Icons.center_focus_strong),
            ),
        ],
      ),
    ],
  );
}
