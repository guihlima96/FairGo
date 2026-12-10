import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../core/driver_location.dart';

class LocationPanel extends StatefulWidget {
  const LocationPanel({
    super.key,
    this.service = const DriverLocation(),
    this.onFix,
  });
  final DriverLocation service;
  final ValueChanged<LocationFix>? onFix;

  @override
  State<LocationPanel> createState() => _LocationPanelState();
}

class _LocationPanelState extends State<LocationPanel> {
  String message = '';
  bool busy = false;

  Future<void> locate() async {
    if (busy) return;
    setState(() => busy = true);
    final outcome = await widget.service.current();
    if (!mounted) return;
    if (outcome is LocationFix) widget.onFix?.call(outcome);
    setState(() {
      busy = false;
      message = switch (outcome) {
        LocationFix(:final category) => switch (category) {
          LocationCategory.precise => 'Localização atual obtida.',
          LocationCategory.approximate => 'Localização aproximada obtida.',
          LocationCategory.lowAccuracy =>
            'Localização obtida com baixa precisão.',
          LocationCategory.lastKnown => 'Última localização conhecida obtida.',
        },
        LocationFailure(:final issue) => switch (issue) {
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
        },
      };
    });
  }

  @override
  void dispose() {
    if (busy) unawaited(widget.service.cancel());
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Padding(
    padding: const EdgeInsets.symmetric(horizontal: 16),
    child: Column(
      mainAxisSize: MainAxisSize.min,
      children: [
        if (message.isNotEmpty)
          Semantics(
            liveRegion: true,
            child: Text(message, textAlign: TextAlign.center),
          ),
        TextButton.icon(
          onPressed: busy ? null : locate,
          icon: const Icon(Icons.my_location),
          label: Text(
            busy
                ? 'Localizando…'
                : message.isEmpty
                ? 'Obter localização'
                : 'Consultar novamente',
          ),
        ),
      ],
    ),
  );
}
