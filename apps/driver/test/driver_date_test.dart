import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:fairgo_driver/core/driver_date.dart';
import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/main.dart';
import 'package:fairgo_driver/shared/driver_date_picker.dart';

void main() {
  test('data civil usa dia/mês/ano na tela e ISO no contrato', () {
    final date = DateTime(2028, 2, 29);
    expect(DriverDate.display(date), '29/02/2028');
    expect(DriverDate.iso(date), '2028-02-29');
  });
  testWidgets('calendário brasileiro, seleção de ano e digitação', (t) async {
    await t.pumpWidget(const FairGoDriverApp());
    await t.pumpAndSettle();
    final config = t.widget<MaterialApp>(find.byType(MaterialApp));
    expect(config.locale, const Locale('pt', 'BR'));
    final boundary = GlobalKey();
    if (const bool.fromEnvironment('CAPTURA_DATAS')) {
      await t.runAsync(() async {
        final bytes = await File(
          '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',
        ).readAsBytes();
        await (FontLoader(
          'Roboto',
        )..addFont(Future.value(ByteData.sublistView(bytes)))).load();
      });
    }
    await t.binding.setSurfaceSize(const Size(400, 800));
    addTearDown(() => t.binding.setSurfaceSize(null));
    DateTime? picked;
    await t.pumpWidget(
      RepaintBoundary(
        key: boundary,
        child: MaterialApp(
          locale: config.locale,
          supportedLocales: config.supportedLocales,
          localizationsDelegates: config.localizationsDelegates,
          theme: driverTheme,
          home: Builder(
            builder: (context) => Scaffold(
              body: TextButton(
                onPressed: () async {
                  picked = await pickDriverDate(context, null);
                },
                child: const Text('Validade'),
              ),
            ),
          ),
        ),
      ),
    );
    Future<void> tap(String text) async {
      await t.tap(find.text(text).last);
      await t.pumpAndSettle();
    }

    await tap('Validade');
    await tap('fevereiro');
    await tap('2028');
    expect(find.textContaining('fevereiro de 2028'), findsWidgets);
    if (const bool.fromEnvironment('CAPTURA_DATAS')) {
      await expectLater(
        find.byKey(boundary),
        matchesGoldenFile('capturas/data-calendario.png'),
      );
    }
    await tap('29');
    await tap('Confirmar');
    expect(picked, DateTime(2028, 2, 29));
    await tap('Validade');
    await tap('Digitar data');
    await t.enterText(find.byType(TextField), '05/11/2030');
    if (const bool.fromEnvironment('CAPTURA_DATAS')) {
      await t.pumpAndSettle();
      await expectLater(
        find.byKey(boundary),
        matchesGoldenFile('capturas/data-manual.png'),
      );
    }
    await tap('Confirmar');
    expect(picked, DateTime(2030, 11, 5));
    await tap('Validade');
    await tap('Cancelar');
    expect(picked, isNull);
  });
}
