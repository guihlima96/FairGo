import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/features/vehicles/vehicle.dart';
import 'package:fairgo_driver/features/vehicles/vehicles_page.dart';
import 'package:fairgo_driver/shared/input_mask.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'driver_api_test.dart' show TestConfig;

const id = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';

class VehiclesApi extends DriverApi {
  VehiclesApi() : super(TestConfig(Uri.parse('https://example.invalid/')));
  Vehicle? saved;
  bool uncertain = false, expired = false;
  int posts = 0, attachments = 0;
  @override
  Future<void> attachPdf(
    String token,
    Vehicle v,
    Uint8List bytes,
    String proof,
  ) async {
    attachments++;
    if (expired) throw const DriverFailure('Sessão encerrada', 401);
    saved = Vehicle(v.id, v.plate, 'PENDENTE', v.data, 'revisao-ficticia');
    if (uncertain) throw const DriverFailure('Resultado incerto');
  }

  @override
  Future<Map<String, dynamic>> analyzePdf(
    String token,
    Uint8List bytes,
  ) async => {
    'documento': 'CRLV',
    'placa': {'estado': 'IDENTIFICADO', 'texto': 'ABC1234'},
    'fabricacao': {'estado': 'IDENTIFICADO', 'numero': 2020},
    'prova': 'fixture',
  };
  @override
  Future<List<Vehicle>> vehicles(String token) async => [?saved];
  @override
  Future<String> createVehicle(String token, String plate) async {
    posts++;
    if (expired) throw const DriverFailure('Sessão encerrada', 401);
    saved = Vehicle(id, Vehicle.normalize(plate), 'PENDENTE', null, null);
    if (uncertain) throw const DriverFailure('Resultado incerto');
    return id;
  }

  @override
  Future<Vehicle> vehicle(String token, String id) async => saved!;
  @override
  Future<void> saveVehicle(String token, String id, VehicleData data) async {
    saved = Vehicle(id, saved!.plate, 'PENDENTE', data, null);
  }
}

void main() {
  testWidgets('seletor, cancelamento, troca, prévia e ano para conferência', (
    t,
  ) async {
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    const channel = MethodChannel('br.fairgo.driver/pdf');
    String? filename;
    messenger.setMockMethodCallHandler(
      channel,
      (call) async => filename == null
          ? null
          : {
              'nome': filename,
              'bytes': Uint8List.fromList([37, 80, 68, 70]),
            },
    );
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    final api = VehiclesApi();
    await t.pumpWidget(
      MaterialApp(
        home: VehiclesPage(
          api: api,
          token: 'fixture',
          back: () {},
          expired: () async {},
        ),
      ),
    );
    await t.pumpAndSettle();
    Future<void> tap(String label) async {
      final w = find.text(label);
      await t.ensureVisible(w);
      await t.tap(w);
      await t.pumpAndSettle();
    }

    await tap('Adicionar veículo');
    const pick = 'Selecionar CRLV-e (PDF até 4 MiB)';
    await tap(pick);
    expect(find.text('Cancelar documento'), findsNothing);
    filename = 'a.pdf';
    await tap(pick);
    expect(find.text('a.pdf'), findsOneWidget);
    filename = 'b.pdf';
    await tap('Substituir PDF');
    expect(find.text('b.pdf'), findsOneWidget);
    await tap('Cancelar documento');
    expect(find.text('b.pdf'), findsNothing);
    await tap(pick);
    expect(api.posts, 0);
    await tap('Cadastrar placa');
    expect(api.saved!.plate, 'ABC1234');
    expect(
      t.widget<TextField>(find.byType(TextField).first).controller!.text,
      '2020',
    );
  });
  testWidgets('anexo existente reconcilia revisão após perda da resposta', (
    t,
  ) async {
    const channel = MethodChannel('br.fairgo.driver/pdf');
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(
      channel,
      (call) async => {
        'nome': 'teste.pdf',
        'bytes': Uint8List.fromList([37, 80, 68, 70]),
      },
    );
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    final api = VehiclesApi()
      ..uncertain = true
      ..saved = Vehicle(
        id,
        'ABC1234',
        'APROVADO',
        const VehicleData(2020, 4, true, '0000002'),
        null,
      );
    await t.pumpWidget(
      MaterialApp(
        home: VehiclesPage(
          api: api,
          token: 'fixture',
          back: () {},
          expired: () async {},
        ),
      ),
    );
    await t.pumpAndSettle();
    Future<void> tap(String label) async {
      final w = find.text(label);
      await t.ensureVisible(w);
      await t.tap(w);
      await t.pumpAndSettle();
    }

    await tap('ABC1234');
    await tap('Selecionar CRLV-e (PDF até 4 MiB)');
    await tap('Confirmar anexo do CRLV-e');
    expect(api.attachments, 1);
    expect(find.text('CRLV anexado'), findsOneWidget);
    expect(find.text('Situação cadastral: PENDENTE'), findsOneWidget);
  });
  test('máscara e limites', () {
    final mask = DigitMask('###-####', plate: true);
    TextEditingValue value(String s, int offset) => TextEditingValue(
      text: s,
      selection: TextSelection.collapsed(offset: offset),
    );
    final paste = mask.formatEditUpdate(value('', 0), value('abc1d23', 7));
    expect(paste.text, 'ABC-1D23');
    expect(mask.formatEditUpdate(paste, value('aBc-1e23', 6)).text, 'ABC-1E23');
    expect(Vehicle.validPlate('abc1234'), isTrue);
    expect(Vehicle.validPlate(paste.text), isTrue);
    expect(Vehicle.validPlate('12A-1D23'), isFalse);
    for (final (year, doors, city) in [
      ('2027', '4', '1234567'),
      ('1885', '4', '1234567'),
      ('2020', '21', '1234567'),
      ('2020', '0', '1234567'),
      ('2020', '4', '123'),
    ]) {
      expect(VehicleData.validate(year, doors, city, 2026), isNotNull);
    }
  });
  for (final size in [const Size(360, 740), const Size(740, 360)]) {
    testWidgets('cadastro incompleto e criação incerta em $size', (t) async {
      await t.binding.setSurfaceSize(size);
      addTearDown(() => t.binding.setSurfaceSize(null));
      final api = VehiclesApi()..uncertain = true;
      await t.pumpWidget(
        MaterialApp(
          home: VehiclesPage(
            api: api,
            token: 'fixture',
            back: () {},
            expired: () async {},
          ),
        ),
      );
      await t.pumpAndSettle();
      Future<void> tap(String label) async {
        final f = find.text(label);
        await t.ensureVisible(f);
        await t.tap(f);
        await t.pumpAndSettle();
      }

      expect(find.text('Nenhum veículo cadastrado.'), findsOneWidget);
      await tap('Adicionar veículo');
      await t.enterText(find.byType(TextField), 'abc1d23');
      final create = t
          .widget<FilledButton>(
            find.widgetWithText(FilledButton, 'Cadastrar placa'),
          )
          .onPressed!;
      create();
      create();
      await t.pumpAndSettle();
      expect(api.posts, 1);
      expect(find.text('CRLV ainda não anexado'), findsOneWidget);
      await t.tap(find.byTooltip('Voltar'));
      await t.pumpAndSettle();
      await tap('ABC1D23');
      expect(find.text('Dados técnicos ainda não informados.'), findsOneWidget);
      expect(t.takeException(), isNull);
    });
  }
  testWidgets('formulário rola acima do teclado em paisagem', (t) async {
    t.view.devicePixelRatio = 1;
    t.view.physicalSize = const Size(740, 360);
    addTearDown(t.view.reset);
    final api = VehiclesApi()
      ..saved = Vehicle(id, 'ABC1D23', 'PENDENTE', null, null);
    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: VehiclesPage(
          api: api,
          token: 'fixture',
          back: () {},
          expired: () async {},
        ),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.text('ABC1D23'));
    await t.pumpAndSettle();
    final year = find.widgetWithText(TextField, 'Ano de fabricação');
    await t.ensureVisible(year);
    await t.showKeyboard(year);
    t.view.viewInsets = const FakeViewPadding(bottom: 140);
    await t.pumpAndSettle();
    final save = find.text('Salvar dados técnicos');
    for (var i = 0; i < 20 && save.hitTestable().evaluate().isEmpty; i++) {
      await t.drag(find.byType(ListView), const Offset(0, -100));
      await t.pumpAndSettle();
    }
    expect(save.hitTestable(), findsOneWidget);
    await t.tap(save);
    await t.pumpAndSettle();
    final mensagem = find.text('Confira o ano de fabricação.');
    for (var i = 0; i < 20 && mensagem.hitTestable().evaluate().isEmpty; i++) {
      await t.drag(find.byType(ListView), const Offset(0, -100));
      await t.pumpAndSettle();
    }
    expect(mensagem.hitTestable(), findsOneWidget);
    expect(t.takeException(), isNull);
  });
  testWidgets('401 durante cadastro encerra a área', (t) async {
    final api = VehiclesApi()..expired = true;
    var expired = false;
    await t.pumpWidget(
      MaterialApp(
        home: VehiclesPage(
          api: api,
          token: 'fixture',
          back: () {},
          expired: () async {
            expired = true;
          },
        ),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.text('Adicionar veículo'));
    await t.pumpAndSettle();
    await t.enterText(find.byType(TextField), 'ABC1234');
    await t.tap(find.text('Cadastrar placa'));
    await t.pumpAndSettle();
    expect(expired, isTrue);
  });
}
