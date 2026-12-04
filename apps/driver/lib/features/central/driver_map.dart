import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/driver_location.dart';
import 'location_panel.dart';
import 'maplibre_poc_map.dart';

class DriverMap extends StatefulWidget {
  const DriverMap({super.key});
  @override
  State<DriverMap> createState() => _DriverMapState();
}

class _DriverMapState extends State<DriverMap> {
  static const bool _useMapLibrePoc =
      String.fromEnvironment('FAIRGO_MAP_POC') == 'maplibre';

  MethodChannel? channel;
  LocationFix? fix;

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

  @override
  Widget build(BuildContext context) {
    if (_useMapLibrePoc) {
      return const MapLibrePocMap();
    }
    return Column(
      children: [
        Expanded(
          child: AndroidView(
            viewType: 'br.fairgo.driver/map',
            onPlatformViewCreated: (id) {
              channel = MethodChannel('br.fairgo.driver/map/$id');
              center();
            },
          ),
        ),
        Row(
          mainAxisAlignment: MainAxisAlignment.center,
          children: [
            Flexible(
              child: LocationPanel(
                onFix: (position) {
                  setState(() => fix = position);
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
}
