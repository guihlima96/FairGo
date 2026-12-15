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
        theme: driverLightAppearance,
        home: DriverCentral(profile: () {}, vehicles: () {}, logout: () {}),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Obter localização'));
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

  testWidgets(
    'funcionalidades indisponíveis mantêm estado offline sem simular dados',
    (t) async {
      simulateAndroidMap(t);
      var profileTaps = 0;
      await t.pumpWidget(
        MaterialApp(
          theme: driverLightAppearance,
          home: DriverCentral(
            profile: () => profileTaps++,
            vehicles: () {},
            logout: () {},
          ),
        ),
      );
      await t.pumpAndSettle();

      expect(find.text('Você está offline'), findsOneWidget);
      expect(find.text('Ficar online'), findsOneWidget);
      expect(find.text('Alta demanda'), findsNothing);
      expect(find.text('Demanda por viagens'), findsNothing);

      for (final (finder, expected) in [
        (
          find.text('Ficar online'),
          'Disponibilidade online ainda indisponível',
        ),
        (find.text('Ganhos'), 'Ganhos ainda indisponível'),
        (find.byTooltip('Destino'), 'Definição de destino ainda indisponível'),
        (find.byTooltip('Notificações'), 'Notificações ainda indisponíveis'),
        (find.byTooltip('Emergência'), 'Área de emergência ainda indisponível'),
      ]) {
        await t.tap(finder);
        await t.pumpAndSettle();
        expect(find.textContaining(expected), findsOneWidget);
        expect(find.text('Você está offline'), findsOneWidget);
      }

      await t.tap(find.text('Conta'));
      expect(profileTaps, 1);
    },
  );

  for (final themeEntry in [
    (name: 'claro', theme: driverLightAppearance),
    (name: 'escuro', theme: driverDarkAppearance),
  ]) {
    for (final size in [const Size(360, 740), const Size(740, 360)]) {
      testWidgets('central offline ${themeEntry.name} em $size', (t) async {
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
        var profiles = 0;
        await t.pumpWidget(
          MaterialApp(
            theme: themeEntry.theme,
            home: RepaintBoundary(
              key: const Key('central'),
              child: DriverCentral(
                profile: () => profiles++,
                vehicles: () {},
                logout: () {},
              ),
            ),
          ),
        );
        await t.pumpAndSettle();
        expect(find.text('Você está offline'), findsOneWidget);
        expect(find.text('Ficar online'), findsOneWidget);
        expect(find.text('Mapa'), findsOneWidget);
        expect(find.text('Ganhos'), findsOneWidget);
        expect(find.text('Conta'), findsOneWidget);
        if (const bool.fromEnvironment('CAPTURA_CENTRAL')) {
          await expectLater(
            find.byKey(const Key('central')),
            matchesGoldenFile(
              'capturas/central-${themeEntry.name}-${size.width.toInt()}.png',
            ),
          );
        }
        await t.tap(find.text('Conta'));
        expect(profiles, 1);
        expect(t.takeException(), isNull);
      });
    }
  }
}
