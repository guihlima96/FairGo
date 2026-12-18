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
        (find.text('Ganhos'), 'Ganhos ainda indisponíveis'),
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

  testWidgets(
    'localização bem-sucedida, falha, expiração e permanência do botão de emergência',
    (t) async {
      var elapsed = 1000;
      final now = DateTime(2026, 12, 16, 12, 0);
      final responses = <Object>[
        'timeout',
        {
          'latitude': -23.19,
          'longitude': -45.88,
          'approximate': false,
          'ageMs': 25000,
        },
        {
          'latitude': -23.20,
          'longitude': -45.89,
          'approximate': false,
          'ageMs': 25000,
        },
        {'latitude': -23.21, 'longitude': -45.90, 'approximate': false},
      ];
      var requests = 0;
      final messenger = t.binding.defaultBinaryMessenger;
      simulateAndroidMap(t);
      messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
        if (call.method == 'current') {
          requests++;
          return responses.removeAt(0);
        }
        return null;
      });
      addTearDown(
        () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
      );

      await t.pumpWidget(
        MaterialApp(
          theme: driverLightAppearance,
          home: DriverCentral(
            profile: () {},
            vehicles: () {},
            logout: () {},
            locationService: DriverLocation(
              clock: () => now,
              elapsedMs: () => elapsed,
            ),
          ),
        ),
      );
      await t.pumpAndSettle();

      // 1) Falha: mensagem exibida, Emergência permanece acessível e sem sobreposição.
      await t.tap(find.byTooltip('Obter localização'));
      await t.pumpAndSettle();
      expect(
        find.text('Tempo esgotado ao obter localização. Tente novamente.'),
        findsOneWidget,
      );
      expect(find.byTooltip('Emergência'), findsOneWidget);
      expect(find.byTooltip('Obter localização'), findsOneWidget);
      expect(find.byTooltip('Atualizar localização'), findsOneWidget);
      final emergencyRectFail = t.getRect(find.byTooltip('Emergência'));
      final pillRectFail = t.getRect(
        find.text('Tempo esgotado ao obter localização. Tente novamente.'),
      );
      expect(emergencyRectFail.overlaps(pillRectFail), isFalse);

      // 2) Sucesso: botão direito vira Recentralizar, Emergência permanece e Atualizar localização funciona.
      await t.tap(find.byTooltip('Obter localização'));
      await t.pumpAndSettle();
      expect(find.text('Localização atual obtida.'), findsOneWidget);
      expect(find.byTooltip('Recentralizar'), findsOneWidget);
      expect(find.byTooltip('Emergência'), findsOneWidget);
      expect(find.byTooltip('Atualizar localização'), findsOneWidget);

      await t.tap(find.byTooltip('Atualizar localização'));
      await t.pumpAndSettle();
      expect(requests, 3);
      expect(find.byTooltip('Emergência'), findsOneWidget);

      // 3) Expiração automática atualiza apresentação e permite nova consulta direta.
      elapsed += 5100;
      await t.pump(const Duration(seconds: 5));
      await t.pump();
      expect(
        find.text('Localização expirada. Consulte novamente.'),
        findsOneWidget,
      );
      expect(find.byTooltip('Obter localização'), findsOneWidget);
      expect(find.byTooltip('Recentralizar'), findsNothing);
      expect(find.byTooltip('Emergência'), findsOneWidget);

      await t.tap(find.byTooltip('Emergência'));
      await t.pumpAndSettle();
      expect(
        find.textContaining('Área de emergência ainda indisponível'),
        findsOneWidget,
      );

      await t.tap(find.byTooltip('Obter localização'));
      await t.pumpAndSettle();
      expect(requests, 4);
      expect(find.text('Localização atual obtida.'), findsOneWidget);
    },
  );

  testWidgets(
    'controles sem sobreposição e acessíveis em diferentes resoluções e escala de texto',
    (t) async {
      final messenger = t.binding.defaultBinaryMessenger;
      simulateAndroidMap(t);
      messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
        return {'latitude': -23.19, 'longitude': -45.88, 'approximate': false};
      });
      addTearDown(
        () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
      );

      for (final size in [
        const Size(320, 568),
        const Size(360, 740),
        const Size(740, 360),
      ]) {
        await t.binding.setSurfaceSize(size);
        addTearDown(() => t.binding.setSurfaceSize(null));
        await t.pumpWidget(
          MediaQuery(
            data: MediaQueryData(
              size: size,
              textScaler: const TextScaler.linear(1.3),
            ),
            child: MaterialApp(
              theme: driverDarkAppearance,
              home: DriverCentral(
                key: ValueKey(size),
                profile: () {},
                vehicles: () {},
                logout: () {},
              ),
            ),
          ),
        );
        await t.pumpAndSettle();
        await t.tap(find.byTooltip('Obter localização'));
        await t.pumpAndSettle();

        final emergency = t.getRect(find.byTooltip('Emergência'));
        final recenter = t.getRect(find.byTooltip('Recentralizar'));
        final refresh = t.getRect(find.byTooltip('Atualizar localização'));
        final dest = t.getRect(find.byTooltip('Destino'));
        final notif = t.getRect(find.byTooltip('Notificações'));

        expect(emergency.width, greaterThanOrEqualTo(48));
        expect(emergency.height, greaterThanOrEqualTo(48));
        expect(recenter.width, greaterThanOrEqualTo(48));
        expect(recenter.height, greaterThanOrEqualTo(48));
        expect(dest.width, greaterThanOrEqualTo(44));
        expect(notif.width, greaterThanOrEqualTo(44));

        expect(emergency.overlaps(recenter), isFalse);
        expect(emergency.overlaps(refresh), isFalse);
        expect(recenter.overlaps(refresh), isFalse);
        expect(dest.overlaps(notif), isFalse);
        expect(t.takeException(), isNull);
      }
    },
  );

  testWidgets(
    'central em regularização exibe pendência e mantém disponibilidade online bloqueada',
    (t) async {
      simulateAndroidMap(t);
      await t.pumpWidget(
        MaterialApp(
          theme: driverLightAppearance,
          home: DriverCentral(
            profile: () {},
            vehicles: () {},
            logout: () {},
            regularizing: true,
          ),
        ),
      );
      await t.pumpAndSettle();
      expect(
        find.text('Você está offline · Regularização pendente'),
        findsOneWidget,
      );
      expect(find.textContaining('Documentação em análise'), findsOneWidget);
      await t.tap(find.text('Ficar online'));
      await t.pumpAndSettle();
      expect(
        find.textContaining('Regularize seus documentos para habilitar'),
        findsOneWidget,
      );
    },
  );
}
