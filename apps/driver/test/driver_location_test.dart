import 'dart:async';

import 'package:fairgo_driver/core/driver_location.dart';
import 'package:fairgo_driver/features/central/location_panel.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('uma consulta em andamento e cancelamento ao sair', (t) async {
    final pending = Completer<Object>();
    final calls = <String>[];
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
      calls.add(call.method);
      if (call.method == 'current') return pending.future;
      return null;
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
    );
    await t.pumpWidget(
      const MaterialApp(home: Scaffold(body: LocationPanel())),
    );
    await t.tap(find.byType(TextButton));
    await t.pump();
    expect(t.widget<TextButton>(find.byType(TextButton)).onPressed, isNull);
    await t.pumpWidget(const SizedBox());
    await t.pump();
    expect(calls, ['current', 'cancel']);
    pending.complete('unavailable');
    await t.pump();
    expect(t.takeException(), isNull);
  });

  testWidgets('consulta manual, falhas recuperáveis e precisão concedida', (
    t,
  ) async {
    final responses = <Object>[
      'denied',
      'blocked',
      'disabled',
      'timeout',
      'unavailable',
      {'latitude': -23.0, 'longitude': -45.0, 'approximate': true},
      {
        'latitude': -23.0,
        'longitude': -45.0,
        'approximate': true,
        'lowAccuracy': true,
        'accuracyMeters': 120.0,
        'provider': 'network',
      },
      {
        'latitude': -23.0,
        'longitude': -45.0,
        'approximate': false,
        'lastKnown': true,
        'accuracyMeters': 20.0,
        'provider': 'gps',
      },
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
      'Tempo esgotado',
      'indisponível',
      'aproximada obtida',
      'baixa precisão',
      'Última localização conhecida',
      'atual obtida',
    ]) {
      await t.tap(find.byType(TextButton));
      await t.pumpAndSettle();
      expect(find.textContaining(expected), findsOneWidget);
    }
    expect(responses, isEmpty);
  });

  testWidgets('rejeita coordenadas inválidas vindas da plataforma', (t) async {
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
      return {'latitude': double.nan, 'longitude': -45.0, 'approximate': false};
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
    );
    final outcome = await const DriverLocation().current();
    expect(
      outcome,
      isA<LocationFailure>().having(
        (f) => f.issue,
        'issue',
        LocationIssue.unavailable,
      ),
    );
  });
}
