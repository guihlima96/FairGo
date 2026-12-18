import 'dart:async';
import 'dart:io';

import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/features/vehicles/vehicle.dart';
import 'package:fairgo_driver/features/vehicles/vehicles_page.dart';
import 'package:fairgo_driver/shared/document_preview.dart';
import 'package:fairgo_driver/shared/input_mask.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import 'driver_api_test.dart' show TestConfig;

const id = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';

class VehiclesApi extends DriverApi {
  VehiclesApi({bool assisted = true})
    : super(TestConfig(Uri.parse('https://example.invalid/'))) {
    crlvAssisted = assisted;
  }
  Vehicle? saved;
  List<Vehicle>? fleet;
  bool uncertain = false,
      uncertainRemoval = false,
      keepOnRemove = false,
      failList = false,
      expired = false,
      offlineRefresh = false;
  DriverFailure? analyzeError, attachError, removeError, listError;
  Completer<void>? attachGate, removeGate;
  Uint8List? existingCrlv;

  @override
  Future<Uint8List?> downloadVehicleCrlv(
    String token,
    String vehicleId,
  ) async => existingCrlv;
  @override
  Future<void> attachManualCrlv(
    String token,
    String vehicleId,
    Uint8List bytes,
  ) async {
    expect(vehicleId, saved!.id);
    attachments++;
    saved = Vehicle(
      vehicleId,
      saved!.plate,
      'PENDENTE',
      saved!.data,
      'revisao-nova',
    );
    if (uncertain) throw const DriverFailure('Resultado incerto');
  }

  int posts = 0, analyses = 0, attachments = 0, removals = 0, listCalls = 0;

  @override
  Future<void> removeVehicle(String token, String vehicleId) async {
    removals++;
    if (removeGate != null) await removeGate!.future;
    if (expired) throw const DriverFailure('Sessão encerrada.', 401);
    if (!keepOnRemove) {
      if (fleet != null) {
        fleet!.removeWhere((v) => v.id == vehicleId);
      } else {
        saved = null;
      }
    }
    if (removeError != null) throw removeError!;
    if (uncertainRemoval) throw const DriverFailure('Resultado incerto');
  }

  @override
  Future<void> attachPdf(
    String token,
    Vehicle v,
    Uint8List bytes,
    String proof,
  ) async {
    attachments++;
    if (attachGate != null) await attachGate!.future;
    if (expired) throw const DriverFailure('Sessão encerrada.', 401);
    if (attachError != null) throw attachError!;
    saved = Vehicle(v.id, v.plate, 'PENDENTE', v.data, 'revisao-ficticia');
    if (uncertain) throw const DriverFailure('Resultado incerto');
  }

  @override
  Future<Map<String, dynamic>> analyzePdf(String token, Uint8List bytes) async {
    analyses++;
    if (expired) throw const DriverFailure('Sessão encerrada.', 401);
    if (analyzeError != null) throw analyzeError!;
    return {
      'documento': 'CRLV',
      'placa': {'estado': 'IDENTIFICADO', 'texto': 'ABC1234'},
      'fabricacao': {'estado': 'IDENTIFICADO', 'numero': 2020},
      'prova': 'fixture',
    };
  }

  @override
  Future<List<Vehicle>> vehicles(String token) async {
    listCalls++;
    if (listError != null) throw listError!;
    if (failList) throw const DriverFailure('Sem conexão');
    if (fleet != null) return List.of(fleet!);
    return [?saved];
  }

  @override
  Future<String> createVehicle(String token, String plate) async {
    posts++;
    if (expired) throw const DriverFailure('Sessão encerrada', 401);
    saved = Vehicle(id, Vehicle.normalize(plate), 'PENDENTE', null, null);
    if (uncertain) throw const DriverFailure('Resultado incerto');
    return id;
  }

  @override
  Future<Vehicle> vehicle(String token, String id) async {
    if (offlineRefresh) {
      offlineRefresh = false;
      throw const DriverFailure(
        'Sem conexão com o servidor. Confira a rede ou o cabo USB.',
      );
    }
    if (fleet != null) {
      return fleet!.firstWhere((v) => v.id == id);
    }
    return saved!;
  }

  @override
  Future<void> saveVehicle(String token, String id, VehicleData data) async {
    saved = Vehicle(id, saved!.plate, 'PENDENTE', data, saved?.crlv);
  }
}

void main() {
  for (final brightness in Brightness.values) {
    testWidgets('Lista, adição e detalhe em ${brightness.name}', (t) async {
      t.platformDispatcher.platformBrightnessTestValue = brightness;
      addTearDown(t.platformDispatcher.clearPlatformBrightnessTestValue);
      await t.binding.setSurfaceSize(const Size(400, 880));
      addTearDown(() => t.binding.setSurfaceSize(null));
      const capture = bool.fromEnvironment('CAPTURA_VEICULOS');
      if (capture) {
        await t.runAsync(() async {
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
      final api = VehiclesApi(assisted: false)
        ..saved = Vehicle(
          id,
          'ABC1D23',
          'PENDENTE',
          VehicleData(2020, 4, true, '3549904'),
          null,
        );
      final boundary = GlobalKey();
      await t.pumpWidget(
        MaterialApp(
          home: RepaintBoundary(
            key: boundary,
            child: VehiclesPage(
              api: api,
              token: 'fixture',
              back: () {},
              expired: () async {},
            ),
          ),
        ),
      );
      await t.pumpAndSettle();
      Future<void> checkScreen(String screen) async {
        expect(
          Theme.of(t.element(find.text('Meus veículos'))).brightness,
          brightness,
        );
        if (capture) {
          await expectLater(
            find.byKey(boundary),
            matchesGoldenFile(
              'capturas/veiculos-$screen-${brightness.name}.png',
            ),
          );
        }
      }

      await checkScreen('lista');
      await t.tap(find.text('Adicionar veículo'));
      await t.pumpAndSettle();
      await checkScreen('adicionar');
      await t.tap(find.byTooltip('Voltar'));
      await t.pumpAndSettle();
      await t.tap(find.text('ABC1D23'));
      await t.pumpAndSettle();
      expect(find.text('Dados técnicos'), findsOneWidget);
      await checkScreen('detalhe');
    });
  }
  testWidgets('CRLV manual independente: cancelar, substituir e reconciliar', (
    t,
  ) async {
    const channel = MethodChannel('br.fairgo.driver/pdf');
    final messenger = t.binding.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(channel, (call) async {
      expect(call.method, 'personal');
      return {
        'nome': 'CRLV sintético.jpg',
        'bytes': Uint8List.fromList([255, 216, 255]),
      };
    });
    addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
    final api = VehiclesApi(assisted: false)
      ..saved = Vehicle(id, 'ABC1234', 'APROVADO', null, 'anterior')
      ..uncertain = true;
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
      final button = find.text(label);
      await t.ensureVisible(button);
      await t.tap(button);
      await t.pumpAndSettle();
    }

    await tap('ABC1234');
    await tap('Substituir CRLV manualmente');
    await tap('Cancelar envio manual');
    expect(api.attachments, 0);
    await tap('Substituir CRLV manualmente');
    await tap('Confirmar envio manual');
    expect(api.attachments, 1);
    expect(api.analyses, 0);
    expect(find.text('Situação cadastral: PENDENTE'), findsOneWidget);
  });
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
      await t.drag(find.byType(Scrollable).first, const Offset(0, -100));
      await t.pumpAndSettle();
    }
    expect(save.hitTestable(), findsOneWidget);
    await t.tap(save);
    await t.pumpAndSettle();
    final mensagem = find.text('Confira o ano de fabricação.');
    for (var i = 0; i < 20 && mensagem.hitTestable().evaluate().isEmpty; i++) {
      await t.drag(find.byType(Scrollable).first, const Offset(0, -100));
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
  testWidgets(
    'funcionalidade desativada oculta análise e preserva cadastro manual',
    (t) async {
      final api = VehiclesApi(assisted: false);
      expect(api.crlvAssisted, isFalse);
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
      await t.tap(find.text('Adicionar veículo'));
      await t.pumpAndSettle();
      expect(find.text('Selecionar CRLV-e (PDF até 4 MiB)'), findsNothing);
      await t.enterText(find.byType(TextField), 'ABC1234');
      await t.tap(find.text('Cadastrar placa'));
      await t.pumpAndSettle();
      expect(find.text('Selecionar CRLV-e (PDF até 4 MiB)'), findsNothing);
      expect(find.text('Confirmar anexo do CRLV-e'), findsNothing);

      await t.enterText(
        find.widgetWithText(TextField, 'Ano de fabricação'),
        '2020',
      );
      await t.enterText(
        find.widgetWithText(TextField, 'Quantidade de portas'),
        '4',
      );
      await t.enterText(
        find.widgetWithText(TextField, 'Código do município (7 dígitos)'),
        '0000002',
      );
      final airControl = find.byType(DropdownButtonFormField<bool>);
      await t.ensureVisible(airControl);
      await t.tap(airControl);
      await t.pumpAndSettle();
      await t.tap(find.text('Sim').last);
      await t.pumpAndSettle();
      final salvar = find.text('Salvar dados técnicos');
      await t.ensureVisible(salvar);
      await t.tap(salvar);
      await t.pumpAndSettle();
      expect(api.saved?.data?.year, 2020);
      expect(find.text('Dados atualizados.'), findsOneWidget);
    },
  );
  testWidgets(
    'formulário não salvo impede confirmação e orienta salvar antes de anexar',
    (t) async {
      const channel = MethodChannel('br.fairgo.driver/pdf');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(
        channel,
        (call) async => {
          'nome': 'crlv.pdf',
          'bytes': Uint8List.fromList([37, 80, 68, 70]),
        },
      );
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      final api = VehiclesApi()
        ..saved = Vehicle(
          id,
          'ABC1234',
          'PENDENTE',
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
        if (w.evaluate().isEmpty) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, 600));
          await t.pumpAndSettle();
        }
        for (var i = 0; i < 15 && w.evaluate().isEmpty; i++) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, -120));
          await t.pumpAndSettle();
        }
        await t.ensureVisible(w);
        await t.tap(w);
        await t.pumpAndSettle();
      }

      Future<void> scrollTop() async {
        await t.drag(find.byType(Scrollable).first, const Offset(0, 400));
        await t.pumpAndSettle();
      }

      await tap('ABC1234');
      await tap('Selecionar CRLV-e (PDF até 4 MiB)');
      expect(find.text('Confirmar anexo do CRLV-e'), findsOneWidget);

      await t.enterText(
        find.widgetWithText(TextField, 'Quantidade de portas'),
        '2',
      );
      await t.pump();
      expect(find.text('Confirmar anexo do CRLV-e'), findsNothing);
      expect(
        find.text(
          'Há alterações técnicas não salvas. Salve e confira os dados antes de confirmar o anexo.',
        ),
        findsOneWidget,
      );

      await t.enterText(
        find.widgetWithText(TextField, 'Ano de fabricação'),
        '2021',
      );
      await t.pump();
      await tap('Salvar dados técnicos');
      await scrollTop();
      expect(find.text('Confirmar anexo do CRLV-e'), findsNothing);
      expect(
        find.text(
          'O ano identificado diverge do cadastro. Confira os dados antes de anexar.',
        ),
        findsOneWidget,
      );

      await t.enterText(
        find.widgetWithText(TextField, 'Ano de fabricação'),
        '2020',
      );
      await t.pump();
      expect(find.text('Confirmar anexo do CRLV-e'), findsNothing);
      expect(
        find.text(
          'Há alterações técnicas não salvas. Salve e confira os dados antes de confirmar o anexo.',
        ),
        findsOneWidget,
      );

      await tap('Salvar dados técnicos');
      await scrollTop();
      expect(api.saved?.data?.doors, 2);
      expect(find.text('Confirmar anexo do CRLV-e'), findsOneWidget);
      await tap('Confirmar anexo do CRLV-e');
      expect(api.attachments, 1);
      expect(find.text('Revisão do CRLV atualizada.'), findsOneWidget);
    },
  );
  testWidgets(
    'revisão obsoleta, confirmações concorrentes e revogação documental',
    (t) async {
      const channel = MethodChannel('br.fairgo.driver/pdf');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(
        channel,
        (call) async => {
          'nome': 'crlv.pdf',
          'bytes': Uint8List.fromList([37, 80, 68, 70]),
        },
      );
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      var revoked = 0;
      final gate = Completer<void>();
      final api = VehiclesApi()
        ..attachGate = gate
        ..attachError = const DriverFailure(
          'Documento, revisão ou dados divergentes. Consulte o veículo.',
          409,
        )
        ..saved = Vehicle(
          id,
          'ABC1234',
          'PENDENTE',
          const VehicleData(2020, 4, true, '0000002'),
          null,
        );
      await t.pumpWidget(
        MaterialApp(
          home: VehiclesPage(
            api: api,
            token: 'fixture',
            back: () {},
            expired: () async {
              revoked++;
            },
          ),
        ),
      );
      await t.pumpAndSettle();
      Future<void> tap(String label) async {
        final w = find.text(label);
        if (w.evaluate().isEmpty) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, 600));
          await t.pumpAndSettle();
        }
        for (var i = 0; i < 15 && w.evaluate().isEmpty; i++) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, -120));
          await t.pumpAndSettle();
        }
        await t.ensureVisible(w);
        await t.tap(w);
        await t.pumpAndSettle();
      }

      await tap('ABC1234');
      await tap('Selecionar CRLV-e (PDF até 4 MiB)');
      // Outra operação já gravou uma revisão no servidor enquanto o formulário estava aberto.
      api.saved = Vehicle(
        id,
        'ABC1234',
        'PENDENTE',
        const VehicleData(2020, 4, true, '0000002'),
        'rev-concorrente',
      );
      final confirm = t
          .widget<OutlinedButton>(
            find.widgetWithText(OutlinedButton, 'Confirmar anexo do CRLV-e'),
          )
          .onPressed!;
      confirm();
      confirm();
      await t.pump();
      expect(api.attachments, 1);
      gate.complete();
      await t.pumpAndSettle();
      expect(api.attachments, 1);
      expect(find.text('CRLV anexado'), findsOneWidget);
      expect(
        find.textContaining('Confira a revisão antes de selecionar novamente.'),
        findsOneWidget,
      );

      // Revogação de sessão na confirmação e na análise.
      api
        ..attachGate = null
        ..attachError = null;
      await tap('Selecionar CRLV-e (PDF até 4 MiB)');
      api.expired = true;
      await tap('Confirmar anexo do CRLV-e');
      expect(revoked, 1);

      await tap('Substituir PDF');
      expect(revoked, 2);
    },
  );
  testWidgets(
    'timeout documental sem reenvio e recuperação após desconexão na resposta',
    (t) async {
      const channel = MethodChannel('br.fairgo.driver/pdf');
      final messenger =
          TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(
        channel,
        (call) async => {
          'nome': 'crlv.pdf',
          'bytes': Uint8List.fromList([37, 80, 68, 70]),
        },
      );
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      final api = VehiclesApi()
        ..analyzeError = const DriverFailure(
          'O servidor demorou para responder. Tente novamente.',
        )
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
        if (w.evaluate().isEmpty) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, 600));
          await t.pumpAndSettle();
        }
        for (var i = 0; i < 15 && w.evaluate().isEmpty; i++) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, -120));
          await t.pumpAndSettle();
        }
        await t.ensureVisible(w);
        await t.tap(w);
        await t.pumpAndSettle();
      }

      await tap('ABC1234');
      await tap('Selecionar CRLV-e (PDF até 4 MiB)');
      expect(api.analyses, 1);
      expect(find.text('Cancelar documento'), findsNothing);
      expect(find.textContaining('demorou para responder'), findsOneWidget);

      api
        ..analyzeError = null
        ..uncertain = true
        ..offlineRefresh = true;
      await tap('Selecionar CRLV-e (PDF até 4 MiB)');
      await tap('Confirmar anexo do CRLV-e');
      expect(api.attachments, 1);
      expect(
        find.textContaining(
          'Atualize a lista e confira a revisão antes de selecionar novamente.',
        ),
        findsOneWidget,
      );

      await tap('Atualizar lista');
      await tap('ABC1234');
      expect(api.attachments, 1);
      expect(find.text('CRLV anexado'), findsOneWidget);
      expect(find.text('Situação cadastral: PENDENTE'), findsOneWidget);
    },
  );

  testWidgets(
    'remoção confirmada permite atualizar a lista sem repetir DELETE',
    (t) async {
      final api = VehiclesApi()
        ..saved = Vehicle(id, 'ABC1D23', 'APROVADO', null, null);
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
      await t.scrollUntilVisible(
        find.text('Remover veículo'),
        160,
        scrollable: find.byType(Scrollable).first,
      );
      await t.pumpAndSettle();
      await t.tap(find.text('Remover veículo'));
      await t.pumpAndSettle();
      expect(find.textContaining('recadastro desta placa'), findsOneWidget);
      api.failList = true;
      await t.tap(find.text('Confirmar remoção'));
      await t.pumpAndSettle();
      expect(find.textContaining('ABC1D23 removido'), findsOneWidget);
      expect(find.text('Remover veículo'), findsNothing);

      expect(
        find.textContaining('Não foi possível atualizar a lista'),
        findsOneWidget,
      );
      api.failList = false;
      await t.tap(find.text('Atualizar lista'));
      await t.pumpAndSettle();
      expect(find.text('Nenhum veículo cadastrado.'), findsOneWidget);
      expect(api.removals, 1);
    },
  );

  testWidgets(
    'remover veículo exige confirmação, atualiza lista e reconcilia resposta incerta',
    (t) async {
      final api = VehiclesApi()
        ..saved = Vehicle(id, 'ABC1D23', 'APROVADO', null, null);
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

      Future<void> scrollAndTap(Finder target) async {
        for (
          var i = 0;
          i < 20 && target.hitTestable().evaluate().isEmpty;
          i++
        ) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, -120));
          await t.pumpAndSettle();
        }
        await t.tap(target);
        await t.pumpAndSettle();
      }

      // Cancela confirmação preservando o veículo.
      await t.tap(find.text('ABC1D23'));
      await t.pumpAndSettle();
      await scrollAndTap(find.text('Remover veículo'));
      expect(
        find.textContaining('ABC1D23 deixará de aparecer'),
        findsOneWidget,
      );
      await t.tap(find.text('Cancelar'));
      await t.pumpAndSettle();
      expect(api.removals, 0);

      // Resposta incerta reconcilia consultando a lista sem repetir DELETE.
      api.uncertainRemoval = true;
      await scrollAndTap(find.text('Remover veículo'));
      await t.tap(find.text('Confirmar remoção'));
      await t.pumpAndSettle();
      expect(api.removals, 1);
      expect(find.text('Nenhum veículo cadastrado.'), findsOneWidget);
      expect(find.textContaining('ABC1D23 removido'), findsOneWidget);
    },
  );

  testWidgets(
    'REV85-06: remoção incerta reconciliada limpa CRLV manual e CRLV-e antes de abrir outro veículo',
    (t) async {
      const idB = 'bbbbbbbb-cccc-dddd-eeee-ffffffffffff';
      final messenger = t.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(
        const MethodChannel('br.fairgo.driver/pdf'),
        (call) async {
          if (call.method == 'personal') {
            return {
              'nome': 'crlv_veiculo_a.jpg',
              'bytes': Uint8List.fromList([255, 216, 255, 217]),
            };
          }
          expect(call.method, 'select');
          return {
            'nome': 'crlv_veiculo_a.pdf',
            'bytes': Uint8List.fromList('%PDF-1.4\n%'.codeUnits),
          };
        },
      );
      addTearDown(() {
        messenger.setMockMethodCallHandler(
          const MethodChannel('br.fairgo.driver/pdf'),
          null,
        );
      });

      Future<void> scrollAndTap(Finder target) async {
        for (
          var i = 0;
          i < 20 && target.hitTestable().evaluate().isEmpty;
          i++
        ) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, -120));
          await t.pumpAndSettle();
        }
        await t.tap(target);
        await t.pumpAndSettle();
      }

      // Cenário 1: CRLV manual selecionado no veículo A -> DELETE incerto -> reconciliado -> veículo B limpo.
      final apiManual = VehiclesApi()
        ..fleet = [
          Vehicle(id, 'ABC1234', 'APROVADO', null, null),
          Vehicle(idB, 'XYZ9876', 'PENDENTE', null, null),
        ]
        ..uncertainRemoval = true;

      await t.pumpWidget(
        MaterialApp(
          theme: driverTheme,
          home: VehiclesPage(
            api: apiManual,
            token: 'fixture',
            back: () {},
            expired: () async {},
          ),
        ),
      );
      await t.pumpAndSettle();
      await t.tap(find.text('ABC1234'));
      await t.pumpAndSettle();
      await t.tap(find.text('Anexar CRLV manualmente'));
      await t.pumpAndSettle();
      expect(find.text('crlv_veiculo_a.jpg'), findsOneWidget);

      await scrollAndTap(find.text('Remover veículo'));
      await t.tap(find.text('Confirmar remoção'));
      await t.pumpAndSettle();
      expect(apiManual.removals, 1);
      expect(
        apiManual.listCalls,
        2,
      ); // 1 inicial + 1 reconciliação (sem GET redundante)
      expect(find.text('ABC1234'), findsNothing);
      expect(find.text('XYZ9876'), findsOneWidget);

      await t.tap(find.text('XYZ9876'));
      await t.pumpAndSettle();
      expect(find.text('crlv_veiculo_a.jpg'), findsNothing);
      expect(find.text('Confirmar envio'), findsNothing);

      // Cenário 2: CRLV-e assistido selecionado no veículo A -> DELETE incerto -> reconciliado -> veículo B limpo.
      final apiAssisted = VehiclesApi(assisted: true)
        ..fleet = [
          Vehicle(id, 'ABC1234', 'APROVADO', null, null),
          Vehicle(idB, 'XYZ9876', 'PENDENTE', null, null),
        ]
        ..uncertainRemoval = true;

      await t.pumpWidget(
        MaterialApp(
          key: const ValueKey('assisted'),
          theme: driverTheme,
          home: VehiclesPage(
            api: apiAssisted,
            token: 'fixture',
            back: () {},
            expired: () async {},
          ),
        ),
      );
      await t.pumpAndSettle();
      await t.tap(find.text('ABC1234'));
      await t.pumpAndSettle();
      await t.tap(find.text('Selecionar CRLV-e (PDF até 4 MiB)'));
      await t.pumpAndSettle();
      expect(find.text('crlv_veiculo_a.pdf'), findsOneWidget);
      expect(
        find.textContaining('Dados extraídos para conferência'),
        findsOneWidget,
      );

      await scrollAndTap(find.text('Remover veículo'));
      await t.tap(find.text('Confirmar remoção'));
      await t.pumpAndSettle();
      expect(apiAssisted.removals, 1);
      expect(apiAssisted.listCalls, 2);

      await t.tap(find.text('XYZ9876'));
      await t.pumpAndSettle();
      expect(find.text('crlv_veiculo_a.pdf'), findsNothing);
      expect(
        find.textContaining('Dados extraídos para conferência'),
        findsNothing,
      );
      expect(find.text('Cancelar documento'), findsNothing);
      expect(find.text('Confirmar anexo do CRLV-e'), findsNothing);
    },
  );

  testWidgets(
    'REV85-06: HTTP 500/502/503/504, falha simultânea na reconciliação e expiração 401',
    (t) async {
      Future<void> scrollAndTap(Finder target) async {
        for (
          var i = 0;
          i < 20 && target.hitTestable().evaluate().isEmpty;
          i++
        ) {
          await t.drag(find.byType(Scrollable).first, const Offset(0, -120));
          await t.pumpAndSettle();
        }
        await t.tap(target);
        await t.pumpAndSettle();
      }

      // 1) HTTP 500, 502, 503 e 504 são tratados como incertos e reconciliados sem repetir DELETE.
      for (final status in [500, 502, 503, 504]) {
        final api5xx = VehiclesApi()
          ..saved = Vehicle(id, 'ABC1D23', 'APROVADO', null, null)
          ..removeError = DriverFailure('Servidor indisponível.', status);
        await t.pumpWidget(
          MaterialApp(
            key: ValueKey('5xx-$status'),
            theme: driverTheme,
            home: VehiclesPage(
              api: api5xx,
              token: 'fixture',
              back: () {},
              expired: () async {},
            ),
          ),
        );
        await t.pumpAndSettle();
        await t.tap(find.text('ABC1D23'));
        await t.pumpAndSettle();
        await scrollAndTap(find.text('Remover veículo'));
        await t.tap(find.text('Confirmar remoção'));
        await t.pumpAndSettle();
        expect(api5xx.removals, 1);
        expect(api5xx.listCalls, 2);
        expect(find.textContaining('ABC1D23 removido'), findsOneWidget);
      }

      // 2) Falha simultânea no DELETE e na reconciliação: sem confirmação falsa e próxima tentativa faz apenas GET.
      final apiBothFail = VehiclesApi()
        ..saved = Vehicle(id, 'ABC1D23', 'APROVADO', null, null)
        ..uncertainRemoval = true;
      await t.pumpWidget(
        MaterialApp(
          key: const ValueKey('both-fail'),
          theme: driverTheme,
          home: VehiclesPage(
            api: apiBothFail,
            token: 'fixture',
            back: () {},
            expired: () async {},
          ),
        ),
      );
      await t.pumpAndSettle();
      await t.tap(find.text('ABC1D23'));
      await t.pumpAndSettle();
      apiBothFail.failList = true;
      await scrollAndTap(find.text('Remover veículo'));
      await t.tap(find.text('Confirmar remoção'));
      await t.pumpAndSettle();
      expect(apiBothFail.removals, 1);
      expect(apiBothFail.listCalls, 2);
      expect(find.textContaining('ABC1D23 removido'), findsNothing);
      expect(
        find.textContaining(
          'Consulte o estado atual antes de tentar novamente',
        ),
        findsOneWidget,
      );

      // Ao recuperar conectividade e tocar em Remover veículo, consulta apenas o GET antes de nova remoção.
      apiBothFail.failList = false;
      await scrollAndTap(find.text('Remover veículo'));
      expect(apiBothFail.removals, 1); // não repetiu DELETE!
      expect(apiBothFail.listCalls, 3);
      expect(find.textContaining('ABC1D23 removido'), findsOneWidget);

      // 3) Expiração de sessão (401) durante remoção preserva fluxo de expiração.
      var expiredCount = 0;
      final api401 = VehiclesApi()
        ..saved = Vehicle(id, 'ABC1D23', 'APROVADO', null, null)
        ..expired = true;
      await t.pumpWidget(
        MaterialApp(
          key: const ValueKey('401'),
          theme: driverTheme,
          home: VehiclesPage(
            api: api401,
            token: 'fixture',
            back: () {},
            expired: () async {
              expiredCount++;
            },
          ),
        ),
      );
      await t.pumpAndSettle();
      await t.tap(find.text('ABC1D23'));
      await t.pumpAndSettle();
      await scrollAndTap(find.text('Remover veículo'));
      await t.tap(find.text('Confirmar remoção'));
      await t.pumpAndSettle();
      expect(expiredCount, 1);
    },
  );

  testWidgets(
    'exibe pré-visualização do CRLV existente e nome do município conhecido',
    (t) async {
      final api = VehiclesApi()
        ..saved = Vehicle(
          id,
          'ABC1D23',
          'APROVADO',
          const VehicleData(2021, 4, true, '3549904'),
          'revisao-crlv',
        )
        ..existingCrlv = Uint8List.fromList([255, 216, 255, 217]);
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
      expect(
        find.text('Município: São José dos Campos - SP (3549904)'),
        findsOneWidget,
      );
      await t.tap(find.text('ABC1D23'));
      await t.pumpAndSettle();
      expect(find.text('CRLV anexado'), findsOneWidget);
      expect(find.byType(DocumentPreview), findsOneWidget);
    },
  );
}
