import 'dart:async';

import 'package:fairgo_driver/core/session_store.dart';
import 'package:fairgo_driver/features/access/session_controller.dart';

import 'dart:convert';
import 'dart:io';
import 'dart:typed_data';

import 'package:fairgo_driver/features/vehicles/vehicle.dart';

import 'package:fairgo_driver/core/api_config.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:flutter_test/flutter_test.dart';

// Só este servidor de teste usa uma porta efêmera de loopback.
class TestConfig implements DriverApiConfig {
  TestConfig(this.base, {this.rotatingSession = false});
  @override
  final Uri base;
  @override
  Uri get perfil => base.resolve('me');
  @override
  final bool rotatingSession;
}

class _Store extends SessionStore {
  _Store() : super('fixture');
  @override
  Future<void> save(Grant grant) async {}
}

void main() {
  late HttpServer server;
  late DriverApi api;
  setUp(() async {
    server = await HttpServer.bind(InternetAddress.loopbackIPv4, 0);
    api = DriverApi(
      TestConfig(Uri.parse('http://127.0.0.1:${server.port}/api/driver/')),
    );
  });
  tearDown(() async {
    await server.close(force: true);
  });

  test('duas renovações simultâneas compartilham um POST real', () async {
    final now = DateTime.now().toUtc();
    final entered = Completer<void>();
    final release = Completer<void>();
    var calls = 0;
    Grant pair(String letter) => Grant(
      'drv_${letter * 64}',
      now.add(const Duration(minutes: 5)),
      refreshToken: 'rfr_${letter * 64}',
      refreshExpires: now.add(const Duration(days: 1)),
    );
    server.listen((request) async {
      calls++;
      expect(request.method, 'POST');
      expect(request.uri.path, '/api/driver/sessoes/renovacao');
      expect(
        request.headers.value('Authorization'),
        'Refresh ${pair('a').refreshToken}',
      );
      if (!entered.isCompleted) entered.complete();
      await release.future;
      request.response.write(jsonEncode(pair('b').toJson()));
      await request.response.close();
    });
    final ctrl = SessionController(api: api, store: _Store())
      ..grant = pair('a');
    addTearDown(ctrl.dispose);
    final first = ctrl.refreshSession();
    await entered.future.timeout(const Duration(seconds: 5));
    final second = ctrl.refreshSession();
    release.complete();
    expect(await first, same(await second));
    expect(ctrl.grant!.token, pair('b').token);
    expect(calls, 1);
  });

  test('contratos de verificação e recuperação', () async {
    const id = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';
    final paths = <String>[];
    server.listen((req) async {
      paths.add(req.uri.path);
      final protected = req.uri.path.contains('verificacoes');
      expect(
        req.headers.value('Authorization'),
        protected ? 'Bearer fixture' : isNull,
      );
      final body = await utf8.decoder.bind(req).join();
      if (req.uri.path.endsWith('solicitacoes')) {
        req.response.statusCode = 202;
        req.response.write(jsonEncode({'desafio': id}));
      } else if (req.uri.path.endsWith('recuperacao')) {
        expect(jsonDecode(body), {'email': 'teste@example.invalid'});
        req.response.statusCode = 202;
      } else {
        expect(
          jsonDecode(body),
          protected
              ? {'desafio': id, 'codigo': '01234567'}
              : {'token': 'fixture', 'novaSenha': 'senha de teste fictícia'},
        );
        req.response.statusCode = 204;
      }
      await req.response.close();
    });
    expect(await api.solicitarCodigo('fixture'), id);
    await api.confirmarCodigo('fixture', id, '01234567');
    await api.recuperar('teste@example.invalid');
    await api.redefinir('fixture', 'senha de teste fictícia');
    expect(paths.length, 4);
  });
  for (final status in [400, 401, 409, 429, 503, 200]) {
    test('confirmação com HTTP $status preserva falha', () async {
      var calls = 0;
      server.listen((req) async {
        calls++;
        req.response.statusCode = status;
        await req.response.close();
      });
      await expectLater(
        api.confirmarCodigo('fixture', 'desafio', '12345678'),
        throwsA(isA<DriverFailure>().having((e) => e.status, 'status', status)),
      );
      expect(calls, 1);
    });
  }
  for (final status in [201, 400, 409, 429, 200]) {
    test('cadastro HTTP $status', () async {
      server.listen((req) async {
        expect(req.method, 'POST');
        expect(req.uri.path, '/api/driver/contas');
        await req.drain<void>();
        req.response.statusCode = status;
        req.response.write(
          '{"id":"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee","situacao":"PENDENTE"}',
        );
        await req.response.close();
      });
      final result = api.cadastrar({'nome': 'Teste'});
      if (status == 201) {
        expect(await result, 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee');
      } else {
        await expectLater(
          result,
          throwsA(
            isA<DriverFailure>().having(
              (e) => e.status,
              'status',
              status == 200 ? null : status,
            ),
          ),
        );
      }
    });
  }
  test('timeout ou desconexão mantém o resultado incerto', () async {
    var calls = 0;
    server.listen((req) {
      calls++;
    });
    final short = DriverApi(
      api.config,
      timeout: const Duration(milliseconds: 200),
    );
    final unknown = throwsA(
      isA<DriverFailure>().having(
        (e) => e.message,
        'mensagem',
        contains('confirmar o resultado'),
      ),
    );
    await expectLater(short.cadastrar({}), unknown);
    expect(calls, 1);
    await server.close(force: true);
    await expectLater(short.cadastrar({}), unknown);
  });
  test('contrato HTTP do login, perfil e logout', () async {
    final requests = <String>[];
    server.listen((request) async {
      requests.add('${request.method} ${request.uri.path}');
      final response = request.response;
      if (request.method == 'POST') {
        expect(request.headers.value('Authorization'), isNull);
        expect(jsonDecode(await utf8.decoder.bind(request).join()), {
          'identificador': 'teste',
          'senha': 'fictícia',
        });
        response.write(
          jsonEncode({'token': 'ficticio', 'expiraEm': '2030-01-01T12:00:00Z'}),
        );
      } else {
        expect(request.headers.value('Authorization'), 'Bearer ficticio');
        if (request.method == 'DELETE') {
          response.statusCode = 204;
        } else {
          response.write('{"nome":"Teste"}');
        }
      }
      await response.close();
    });
    final grant = await api.login('teste', 'fictícia');
    expect(await api.name(grant.token), 'Teste');
    await api.logout(grant.token);
    expect(requests, [
      'POST /api/driver/sessoes',
      'GET /api/driver/me',
      'DELETE /api/driver/sessoes/atual',
    ]);
  });

  for (final status in [401, 429, 503, 307]) {
    test(
      'trata HTTP $status sem expor resposta nem seguir redirecionamento',
      () async {
        var calls = 0;
        server.listen((request) async {
          calls++;
          request.response.statusCode = status;
          if (status == 307) request.response.headers.set('Location', '/outro');
          request.response.write('informação interna');
          await request.response.close();
        });
        await expectLater(
          api.login('teste', 'fictícia'),
          throwsA(
            isA<DriverFailure>()
                .having(
                  (e) => e.message,
                  'mensagem',
                  isNot(contains('interna')),
                )
                .having(
                  (e) => e.status,
                  'status',
                  status == 401 || status == 429 ? status : null,
                ),
          ),
        );
        expect(calls, 1);
      },
    );
  }
  test('servidor desconectado', () async {
    await server.close(force: true);
    await expectLater(
      api.login('teste', 'fictícia'),
      throwsA(
        isA<DriverFailure>().having(
          (e) => e.message,
          'mensagem',
          contains('Sem conexão'),
        ),
      ),
    );
  });
  test('contratos autenticados 201/204, releitura e erros de titularidade e conflito', () async {
    const id = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';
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
  test('disponibilidade documental desativada por padrão e atualizada por cabeçalho', () async {
    expect(api.crlvAssisted, isFalse);
    String? headerValue;
    var analysisStatus = 404;
    server.listen((req) async {
      await req.drain<void>();
      if (headerValue != null) {
        req.response.headers.set('X-FairGo-Crlv-Assistido', headerValue);
      }
      if (req.uri.path.endsWith('/analise')) {
        req.response.statusCode = analysisStatus;
      } else {
        req.response.headers.contentType = ContentType.json;
        req.response.write('[]');
      }
      await req.response.close();
    });
    await api.vehicles('fixture');
    expect(api.crlvAssisted, isFalse);

    headerValue = 'true';
    await api.vehicles('fixture');
    expect(api.crlvAssisted, isTrue);

    headerValue = null;
    await expectLater(
      api.analyzePdf('fixture', Uint8List.fromList([37, 80, 68, 70])),
      throwsA(isA<DriverFailure>().having((e) => e.status, 'status', 404)),
    );
    expect(api.crlvAssisted, isFalse);

    headerValue = 'true';
    await api.vehicles('fixture');
    expect(api.crlvAssisted, isTrue);
    headerValue = 'false';
    await api.vehicles('fixture');
    expect(api.crlvAssisted, isFalse);
  });
  test('CRLV manual envia JPEG e PDF sem prova assistida', () async {
    const id = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';
    server.listen((req) async {
      expect(req.method, 'PUT');
      expect(req.uri.path, endsWith('/veiculos/$id/crlv'));
      expect(req.headers.value('Authorization'), 'Bearer fixture');
      expect(req.headers.value('X-FairGo-Analise'), isNull);
      expect(req.headers.value('X-FairGo-Revisao'), isNull);
      final raw = await req.fold<List<int>>([], (a, b) => a..addAll(b));
      final contents = latin1.decode(raw);
      expect(contents, contains('name="arquivo"'));
      expect(
        contents,
        contains(
          contents.contains('crlv.jpg') ? 'image/jpeg' : 'application/pdf',
        ),
      );
      req.response.write('{}');
      await req.response.close();
    });
    await api.attachManualCrlv(
      'fixture',
      id,
      Uint8List.fromList([255, 216, 255]),
    );
    await api.attachManualCrlv(
      'fixture',
      id,
      Uint8List.fromList([37, 80, 68, 70, 45]),
    );
  });
  test('timeout documental separado do convencional e sem repetição automática de upload', () async {
    const id = 'aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee';
    final pdf = Uint8List.fromList([37, 80, 68, 70]);
    final vehicle = Vehicle(id, 'ABC1D23', 'PENDENTE', null, 'rev-1');
    var calls = 0;
    var hang = false;
    server.listen((req) async {
      calls++;
      final raw = await req.fold<List<int>>([], (a, b) => a..addAll(b));
      if (hang) return;
      await Future<void>.delayed(const Duration(milliseconds: 240));
      req.response.headers.contentType = ContentType.json;
      if (req.uri.path.endsWith('/analise')) {
        expect(ascii.decode(raw, allowInvalid: true), contains('crlv.pdf'));
        req.response.write(jsonEncode({'documento': 'CRLV', 'prova': 'ok'}));
      } else if (req.uri.path.endsWith('/crlv')) {
        expect(req.headers.value('X-FairGo-Analise'), 'ok');
        expect(req.headers.value('X-FairGo-Revisao'), 'rev-1');
        req.response.write(jsonEncode({'id': id}));
      } else {
        req.response.write('[]');
      }
      await req.response.close();
    });
    final custom = DriverApi(
      api.config,
      timeout: const Duration(milliseconds: 100),
      documentTimeout: const Duration(milliseconds: 2000),
    );
    await expectLater(
      custom.vehicles('fixture'),
      throwsA(
        isA<DriverFailure>().having(
          (e) => e.message,
          'mensagem',
          contains('demorou para responder'),
        ),
      ),
    );
    expect(calls, 1);

    final preview = await custom.analyzePdf('fixture', pdf);
    expect(preview['prova'], 'ok');
    expect(calls, 2);

    await custom.attachPdf('fixture', vehicle, pdf, 'ok');
    expect(calls, 3);

    hang = true;
    await expectLater(
      custom.analyzePdf('fixture', pdf),
      throwsA(
        isA<DriverFailure>().having(
          (e) => e.message,
          'mensagem',
          contains('demorou para responder'),
        ),
      ),
    );
    expect(calls, 4);

    await expectLater(
      custom.attachPdf('fixture', vehicle, pdf, 'ok'),
      throwsA(
        isA<DriverFailure>().having(
          (e) => e.message,
          'mensagem',
          contains('demorou para responder'),
        ),
      ),
    );
    expect(calls, 5);
  });

  test(
    'login rotativo e renovação via HTTP sem fallback para legado',
    () async {
      final rotApi = DriverApi(
        TestConfig(
          Uri.parse('http://127.0.0.1:${server.port}/api/driver/'),
          rotatingSession: true,
        ),
      );
      final requests = <(String, String, String?)>[];
      var loginStatus = 503;
      var renewStatus = 200;
      server.listen((req) async {
        await req.drain<void>();
        final sessaoHeader = req.headers.value('fairgo-sessao');
        final authHeader = req.headers.value(HttpHeaders.authorizationHeader);
        requests.add((req.method, req.uri.path, sessaoHeader ?? authHeader));
        if (req.uri.path.endsWith('/sessoes')) {
          req.response.statusCode = loginStatus;
          if (loginStatus == 200) {
            req.response.headers.contentType = ContentType.json;
            req.response.write(
              jsonEncode({
                'token': 'drv_${'a' * 64}',
                'expiraEm': '2026-12-10T18:05:00Z',
                'renovacao': 'rfr_${'b' * 64}',
                'renovacaoExpiraEm': '2026-12-17T18:00:00Z',
              }),
            );
          }
        } else if (req.uri.path.endsWith('/sessoes/renovacao')) {
          req.response.statusCode = renewStatus;
          if (renewStatus == 200) {
            req.response.headers.contentType = ContentType.json;
            req.response.write(
              jsonEncode({
                'token': 'drv_${'c' * 64}',
                'expiraEm': '2026-12-10T18:10:00Z',
                'renovacao': 'rfr_${'d' * 64}',
                'renovacaoExpiraEm': '2026-12-17T18:00:00Z',
              }),
            );
          }
        }
        await req.response.close();
      });

      await expectLater(
        () => rotApi.login('driver@example.invalid', 'secret'),
        throwsA(isA<DriverFailure>().having((e) => e.status, 'status', 503)),
      );
      expect(requests, [('POST', '/api/driver/sessoes', 'rotativa')]);

      loginStatus = 200;
      final grant = await rotApi.login('driver@example.invalid', 'secret');
      expect(grant.isRotating, isTrue);
      expect(grant.refreshToken, 'rfr_${'b' * 64}');

      final renewed = await rotApi.renovar(grant.refreshToken!);
      expect(renewed.token, 'drv_${'c' * 64}');
      expect(requests.last, (
        'POST',
        '/api/driver/sessoes/renovacao',
        'Refresh rfr_${'b' * 64}',
      ));

      renewStatus = 429;
      await expectLater(
        () => rotApi.renovar(renewed.refreshToken!),
        throwsA(isA<DriverFailure>().having((e) => e.status, 'status', 429)),
      );
    },
  );
}
