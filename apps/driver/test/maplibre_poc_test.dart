import 'package:fairgo_driver/core/driver_location.dart';
import 'package:fairgo_driver/features/central/maplibre_poc_map.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'map_test_support.dart';

void main() {
  testWidgets(
    'PoC MapLibre envia showFix, recentraliza e trata falha de estilo',
    (t) async {
      simulateAndroidMap(t);
      final messenger = t.binding.defaultBinaryMessenger;
      var requests = 0;
      messenger.setMockMethodCallHandler(DriverLocation.channel, (call) async {
        requests++;
        return {'latitude': -23.19, 'longitude': -45.88, 'approximate': false};
      });
      addTearDown(
        () => messenger.setMockMethodCallHandler(DriverLocation.channel, null),
      );

      await t.pumpWidget(
        const MaterialApp(home: Scaffold(body: MapLibrePocMap())),
      );
      await t.pumpAndSettle();

      final view = t.widget<AndroidView>(find.byType(AndroidView));
      expect(view.viewType, 'br.fairgo.driver/map_poc_maplibre');

      final calls = <MethodCall>[];
      const channel = MethodChannel('br.fairgo.driver/map_poc_maplibre/7');
      messenger.setMockMethodCallHandler(channel, (call) async {
        calls.add(call);
        return null;
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));

      view.onPlatformViewCreated!(7);
      await t.tap(find.text('Obter localização'));
      await t.pumpAndSettle();
      await t.tap(find.byTooltip('Recentralizar'));
      await t.pumpAndSettle();

      expect(requests, 1);
      expect(calls.map((c) => c.method), ['showFix', 'showFix']);
      expect(calls.last.arguments, {
        'latitude': -23.19,
        'longitude': -45.88,
        'approximate': false,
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
    },
  );
}
