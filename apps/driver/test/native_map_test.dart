import 'package:fairgo_driver/core/driver_location.dart';
import 'package:fairgo_driver/features/central/driver_map.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'map_test_support.dart';

void main() {
  testWidgets('MapLibre envia showFix, recentraliza e trata falha de estilo', (
    t,
  ) async {
    final messenger = t.binding.defaultBinaryMessenger;
    final calls = <MethodCall>[];
    late MethodChannel channel;
    simulateAndroidMap(
      t,
      created: (id) {
        channel = MethodChannel('br.fairgo.driver/map/$id');
        messenger.setMockMethodCallHandler(channel, (call) async {
          calls.add(call);
          return null;
        });
        addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      },
    );
    var requests = 0;
    messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
      requests++;
      return {'latitude': -23.19, 'longitude': -45.88, 'approximate': false};
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
    );

    await t.pumpWidget(const MaterialApp(home: Scaffold(body: DriverMap())));
    await t.pumpAndSettle();

    await t.tap(find.text('Obter localização'));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Recentralizar'));
    await t.pumpAndSettle();

    expect(requests, 1);
    expect(calls.map((c) => c.method), ['styleFailed', 'showFix', 'showFix']);
    expect(calls[1].arguments, {
      'latitude': -23.19,
      'longitude': -45.88,
      'approximate': false,
      'recenter': false,
    });
    expect(calls.last.arguments, {
      'latitude': -23.19,
      'longitude': -45.88,
      'approximate': false,
      'recenter': true,
    });

    // Simula erro de carregamento de estilo vindo do PlatformView nativo e retry.
    await messenger.handlePlatformMessage(
      channel.name,
      const StandardMethodCodec().encodeMethodCall(
        const MethodCall('onLoadError', 'offline'),
      ),
      (data) {},
    );
    await t.pumpAndSettle();
    expect(
      find.text('Não foi possível carregar o estilo vetorial.'),
      findsOneWidget,
    );

    await t.tap(find.text('Tentar novamente'));
    await t.pumpAndSettle();
    expect(calls.last.method, 'retryStyle');

    final surface = t.widget<AndroidViewSurface>(
      find.byType(AndroidViewSurface),
    );
    expect(surface.gestureRecognizers, isEmpty);
  });

  testWidgets('recentralizar após expiração limpa posição e solicita nova', (
    t,
  ) async {
    final now = DateTime(2026, 12, 10, 12, 0, 0);
    var elapsed = 1000;
    final messenger = t.binding.defaultBinaryMessenger;
    final calls = <MethodCall>[];
    simulateAndroidMap(
      t,
      created: (id) {
        final channel = MethodChannel('br.fairgo.driver/map/$id');
        messenger.setMockMethodCallHandler(channel, (call) async {
          calls.add(call);
          return null;
        });
        addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      },
    );
    messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
      return {
        'latitude': -23.19,
        'longitude': -45.88,
        'approximate': false,
        'ageMs': 5000,
      };
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
    );

    await t.pumpWidget(
      MaterialApp(
        home: Scaffold(
          body: DriverMap(
            clock: () => now,
            elapsedMs: () => elapsed,
            locationService: DriverLocation(
              clock: () => now,
              elapsedMs: () => elapsed,
            ),
          ),
        ),
      ),
    );
    await t.pumpAndSettle();

    await t.tap(find.text('Obter localização'));
    await t.pumpAndSettle();
    expect(find.byTooltip('Recentralizar'), findsOneWidget);

    // Expira a posição atual após 30 s (5 s de ageMs + 26 s decorridos > 30 s).
    elapsed += 26000;
    await t.tap(find.byTooltip('Recentralizar'));
    await t.pumpAndSettle();

    expect(
      calls.where(
        (c) =>
            c.method == 'showFix' &&
            c.arguments is Map &&
            (c.arguments as Map)['recenter'] == true,
      ),
      isEmpty,
    );
    expect(
      find.text('Localização expirada. Consulte novamente.'),
      findsOneWidget,
    );
    expect(find.byTooltip('Recentralizar'), findsNothing);
  });

  testWidgets(
    'descarta posição já expirada e preserva lastKnown dentro de 2 min',
    (t) async {
      final now = DateTime(2026, 12, 10, 12, 0, 0);
      var elapsed = 1000;
      var response = <String, Object>{
        'latitude': -23.19,
        'longitude': -45.88,
        'approximate': false,
        'ageMs': 35000,
      };
      final messenger = t.binding.defaultBinaryMessenger;
      final calls = <MethodCall>[];
      simulateAndroidMap(
        t,
        created: (id) {
          final channel = MethodChannel('br.fairgo.driver/map/$id');
          messenger.setMockMethodCallHandler(channel, (call) async {
            calls.add(call);
            return null;
          });
          addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
        },
      );
      messenger.setMockMethodCallHandler(
        DriverLocation.channel,
        (call) async => response,
      );
      addTearDown(
        () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
      );

      await t.pumpWidget(
        MaterialApp(
          home: Scaffold(
            body: DriverMap(
              clock: () => now,
              elapsedMs: () => elapsed,
              locationService: DriverLocation(
                clock: () => now,
                elapsedMs: () => elapsed,
              ),
            ),
          ),
        ),
      );
      await t.pumpAndSettle();

      // Posição live com ageMs > 30s não deve enviar showFix nem habilitar Recentralizar.
      await t.tap(find.text('Obter localização'));
      await t.pumpAndSettle();
      expect(calls.where((c) => c.method == 'showFix'), isEmpty);
      expect(find.byTooltip('Recentralizar'), findsNothing);

      // Posição lastKnown com ageMs 60s é válida até 120s.
      response = {
        'latitude': -23.19,
        'longitude': -45.88,
        'approximate': false,
        'lastKnown': true,
        'ageMs': 60000,
      };
      await t.tap(find.text('Consultar novamente'));
      await t.pumpAndSettle();
      expect(calls.where((c) => c.method == 'showFix'), hasLength(1));
      expect(find.byTooltip('Recentralizar'), findsOneWidget);

      // Após +61s (total 121s > 120s), lastKnown expira.
      elapsed += 61000;
      await t.tap(find.byTooltip('Recentralizar'));
      await t.pumpAndSettle();
      expect(
        calls.where(
          (c) =>
              c.method == 'showFix' &&
              c.arguments is Map &&
              (c.arguments as Map)['recenter'] == true,
        ),
        isEmpty,
      );
      expect(find.byTooltip('Recentralizar'), findsNothing);
    },
  );
}
