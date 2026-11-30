import 'dart:convert';
import 'dart:io';

import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/features/vehicles/vehicle.dart';
import 'package:fairgo_driver/features/vehicles/vehicles_page.dart';
import 'package:fairgo_driver/shared/input_mask.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

import 'driver_api_test.dart' show TestConfig;

const id = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';

class VehiclesApi extends DriverApi {
  VehiclesApi() : super(TestConfig(Uri.parse('https://example.invalid/')));
  Vehicle? saved;
  bool uncertain = false, expired = false;
  int posts = 0;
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
      await t.view.resetPhysicalSizeAfterTest(t, size);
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
      await tap('Cadastrar placa');
      expect(api.posts, 1);
      expect(find.text('CRLV ainda não anexado'), findsOneWidget);
      await t.tap(find.byTooltip('Voltar'));
      await t.pumpAndSettle();
      await tap('ABC1D23');
      expect(find.text('Dados técnicos ainda não informados.'), findsOneWidget);
      expect(t.takeException(), isNull);
    });
  }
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
  test('contratos autenticados 201/204, releitura e erros de titularidade e conflito', () async {
    final server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    addTearDown(() => server.close(force: true));
    final api = DriverApi(
      TestConfig(Uri.parse('http://127.0.0.1:${server.port}/api/driver/')),
    );
    Map<String, dynamic>? data;
    var created = false;
    final json = {
      'id': id,
      'placa': 'ABC1D23',
      'situacao': 'PENDENTE',
      'revisaoCrlv': null,
    };
    server.listen((req) async {
      expect(req.headers.value('Authorization'), 'Bearer fixture');
      final path = req.uri.path;
      if (req.method == 'POST') {
        expect(jsonDecode(await utf8.decoder.bind(req).join()), {
          'placa': 'ABC1D23',
        });
        req.response.statusCode = created ? 409 : 201;
        created = true;
        req.response.write(jsonEncode(json));
      } else if (req.method == 'PUT') {
        expect(path, '/api/driver/veiculos/$id/dados');
        data = jsonDecode(
          await utf8.decoder.bind(req).join(),
        ) as Map<String, dynamic>;
        req.response.statusCode = 204;
      } else if (path.endsWith('/veiculos')) {
        req.response.write(
          jsonEncode([
            if (created) {...json, 'dados': data},
          ]),
        );
      } else if (path.endsWith(id)) {
        req.response.write(jsonEncode({...json, 'dados': data}));
      } else {
        req.response.statusCode = 404;
      }
      await req.response.close();
    });
    expect(await api.vehicles('fixture'), isEmpty);
    expect(await api.createVehicle('fixture', 'abc-1d23'), id);
    expect((await api.vehicles('fixture')).single.data, isNull);
    await expectLater(
      api.createVehicle('fixture', 'ABC1D23'),
      throwsA(isA<DriverFailure>().having((e) => e.status, 'status', 409)),
    );
    await api.saveVehicle(
      'fixture',
      id,
      const VehicleData(2020, 4, false, '0123456'),
    );
    expect(data, {
      'anoFabricacao': 2020,
      'portas': 4,
      'arCondicionado': false,
      'municipio': '0123456',
    });
    expect((await api.vehicle('fixture', id)).data!.year, 2020);
    await expectLater(
      api.vehicle('fixture', id.replaceFirst('a', 'b')),
      throwsA(isA<DriverFailure>().having((e) => e.status, 'status', 404)),
    );
  });
}

extension on TestFlutterView {
  Future<void> resetPhysicalSizeAfterTest(
    WidgetTester tester,
    Size size,
  ) async {
    await tester.binding.setSurfaceSize(size);
    addTearDown(() => tester.binding.setSurfaceSize(null));
  }
}
