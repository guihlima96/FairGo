import 'map_test_support.dart';

import 'package:fairgo_driver/core/driver_location.dart';

import 'dart:io';

import 'package:flutter/services.dart';
import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/features/central/driver_central.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  testWidgets('posição e recentralização reutilizam uma única consulta', (
    t,
  ) async {
    final messenger = t.binding.defaultBinaryMessenger;
    final moves = <MethodCall>[];
    late MethodChannel channel;
    simulateAndroidMap(
      t,
      created: (id) {
        channel = MethodChannel('br.fairgo.driver/map/$id');
        messenger.setMockMethodCallHandler(channel, (call) async {
          moves.add(call);
          return null;
        });
        addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      },
    );
    var requests = 0;
    messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
      requests++;
      return {'latitude': -23.19, 'longitude': -45.88, 'approximate': true};
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
    );
    await t.pumpWidget(
      MaterialApp(
        home: DriverCentral(profile: () {}, vehicles: () {}, logout: () {}),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.text('Obter localização'));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Recentralizar'));
    await t.pumpAndSettle();
    expect(requests, 1);
    expect(moves.map((c) => c.method), ['styleFailed', 'showFix', 'showFix']);
    expect(moves[1].arguments, {
      'latitude': -23.19,
      'longitude': -45.88,
      'approximate': true,
      'recenter': false,
    });
    expect(moves.last.arguments, {
      'latitude': -23.19,
      'longitude': -45.88,
      'approximate': true,
      'recenter': true,
    });
  });

  for (final size in [const Size(360, 740), const Size(740, 360)]) {
    testWidgets('central offline em $size', (t) async {
      simulateAndroidMap(t);
      if (const bool.fromEnvironment('CAPTURA_CENTRAL')) {
        await t.runAsync(() async {
          final bytes = await File(
            '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',
          ).readAsBytes();
          final loader = FontLoader('Roboto')
            ..addFont(Future.value(ByteData.sublistView(bytes)));
          await loader.load();
        });
      }
      await t.binding.setSurfaceSize(size);
      addTearDown(() => t.binding.setSurfaceSize(null));
      var vehicles = 0;
      await t.pumpWidget(
        MaterialApp(
          theme: driverTheme,
          home: RepaintBoundary(
            key: const Key('central'),
            child: DriverCentral(
              profile: () {},
              vehicles: () {
                vehicles++;
              },
              logout: () {},
            ),
          ),
        ),
      );
      await t.pumpAndSettle();
      expect(find.text('Offline'), findsOneWidget);
      if (const bool.fromEnvironment('CAPTURA_CENTRAL')) {
        await expectLater(
          find.byKey(const Key('central')),
          matchesGoldenFile('capturas/central-${size.width.toInt()}.png'),
        );
      }
      await t.tap(find.byTooltip('Meus veículos'));
      expect(vehicles, 1);
      expect(t.takeException(), isNull);
    });
  }
}
