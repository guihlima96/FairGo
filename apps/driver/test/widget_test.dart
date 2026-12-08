import 'dart:io';

import 'package:flutter/services.dart';
import 'package:fairgo_driver/main.dart';
import 'package:fairgo_driver/core/session_store.dart';
import 'package:material_ui/material_ui.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  for (final brightness in Brightness.values) {
    testWidgets('Boas-vindas em ${brightness.name} e retorno das rotas', (
      tester,
    ) async {
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(
        SessionStore.channel,
        (call) async => null,
      );
      addTearDown(
        () => messenger.setMockMethodCallHandler(SessionStore.channel, null),
      );
      tester.platformDispatcher.platformBrightnessTestValue = brightness;
      addTearDown(tester.platformDispatcher.clearPlatformBrightnessTestValue);
      await tester.binding.setSurfaceSize(const Size(360, 800));
      addTearDown(() => tester.binding.setSurfaceSize(null));
      const capture = bool.fromEnvironment('CAPTURA_BOAS_VINDAS');
      if (capture) {
        await tester.runAsync(() async {
          final fonts = FontLoader('Roboto');
          for (final weight in ['', '-Bold']) {
            final bytes = await File(
              '/usr/share/fonts/truetype/dejavu/DejaVuSans$weight.ttf',
            ).readAsBytes();
            fonts.addFont(Future.value(ByteData.sublistView(bytes)));
          }
          await fonts.load();
        });
      }
      final boundary = GlobalKey();
      await tester.pumpWidget(
        RepaintBoundary(key: boundary, child: const FairGoDriverApp()),
      );
      expect(find.text('Boas-vindas'), findsOneWidget);
      final theme = Theme.of(tester.element(find.byType(Scaffold)));
      expect(theme.brightness, brightness);
      expect(find.text('App do motorista'), findsOneWidget);
      if (capture) {
        await expectLater(
          find.byKey(boundary),
          matchesGoldenFile('capturas/boas-vindas-${brightness.name}.png'),
        );
      }
      await expectLater(tester, meetsGuideline(textContrastGuideline));
      await tester.binding.setSurfaceSize(const Size(320, 420));
      tester.platformDispatcher.textScaleFactorTestValue = 1.8;
      addTearDown(tester.platformDispatcher.clearTextScaleFactorTestValue);
      await tester.pumpAndSettle();
      expect(tester.takeException(), isNull);
      await tester.ensureVisible(find.text('Criar conta'));
      expect(find.text('Criar conta').hitTestable(), findsOneWidget);
      tester.platformDispatcher.clearTextScaleFactorTestValue();
      await tester.binding.setSurfaceSize(const Size(360, 800));
      await tester.pumpAndSettle();
      for (final label in ['Entrar', 'Criar conta']) {
        await tester.ensureVisible(find.text(label));
        await tester.tap(find.text(label));
        await tester.pumpAndSettle();

        if (label == 'Entrar') {
          expect(find.byType(TextField), findsNWidgets(2));
          await tester.binding.handlePopRoute();
        } else {
          expect(find.text('Celular com DDD'), findsOneWidget);
          await tester.tap(find.byTooltip('Voltar'));
        }
        await tester.pumpAndSettle();
        expect(find.text('Boas-vindas'), findsOneWidget);
      }
    });
  }
}
