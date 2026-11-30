import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/features/vehicles/vehicle.dart';
import 'package:fairgo_driver/features/vehicles/vehicle_card.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

void main() {
  test('contraste dos pares de texto e ação', () {
    for (final (light, dark) in [
      (Colors.white, electricBlue),
      (Colors.white, navy),
      (accentBlue, background),
      (outline, navy),
    ]) {
      expect(
        (light.computeLuminance() + 0.05) / (dark.computeLuminance() + 0.05),
        greaterThanOrEqualTo(4.5),
      );
    }
  });
  testWidgets('cartão anuncia ação e mostra os dados com texto ampliado', (
    t,
  ) async {
    final semantics = t.ensureSemantics();
    addTearDown(semantics.dispose);
    await t.binding.setSurfaceSize(const Size(320, 480));
    addTearDown(() => t.binding.setSurfaceSize(null));
    var opened = false;
    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: Scaffold(
          body: MediaQuery(
            data: const MediaQueryData(textScaler: TextScaler.linear(2)),
            child: ListView(
              children: [
                VehicleCard(
                  vehicle: Vehicle(
                    'fixture',
                    'ABC1D23',
                    'PENDENTE',
                    const VehicleData(2020, 4, true, '3549904'),
                    null,
                  ),
                  onTap: () => opened = true,
                ),
              ],
            ),
          ),
        ),
      ),
    );
    expect(find.text('Situação cadastral: PENDENTE'), findsOneWidget);
    expect(find.textContaining('4 portas'), findsOneWidget);
    expect(find.textContaining('3549904'), findsOneWidget);
    expect(find.bySemanticsLabel(RegExp('ABC1D23')), findsWidgets);
    await t.tap(find.text('ABC1D23'));
    expect(opened, isTrue);
    expect(t.takeException(), isNull);
  });
}
