import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/features/central/driver_central.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  for (final size in [const Size(360, 740), const Size(740, 360)]) {
    testWidgets('central offline em $size', (t) async {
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
