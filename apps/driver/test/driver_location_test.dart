import 'package:fairgo_driver/core/driver_location.dart';
import 'package:fairgo_driver/features/central/location_panel.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('consulta manual, falhas recuperáveis e precisão concedida', (
    t,
  ) async {
    final responses = <Object>[
      'denied',
      'blocked',
      'disabled',
      'unavailable',
      {'latitude': -23.0, 'longitude': -45.0, 'approximate': true},
      {'latitude': -23.0, 'longitude': -45.0, 'approximate': false},
    ];
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
      expect(call.method, 'current');
      return responses.removeAt(0);
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
    );
    await t.pumpWidget(
      const MaterialApp(home: Scaffold(body: LocationPanel())),
    );
    for (final expected in [
      'Permissão negada',
      'configurações',
      'Ative',
      'indisponível',
      'aproximada obtida',
      'atual obtida',
    ]) {
      await t.tap(find.byType(TextButton));
      await t.pumpAndSettle();
      expect(find.textContaining(expected), findsOneWidget);
    }
    expect(responses, isEmpty);
  });
}
