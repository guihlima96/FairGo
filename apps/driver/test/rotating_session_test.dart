import 'dart:async';
import 'dart:convert';

import 'package:fairgo_driver/core/api_config.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/core/session_store.dart';
import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/features/access/driver_session.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

class _FakeMemoryStore extends SessionStore {
  _FakeMemoryStore(super.origin);
  String? raw;
  bool failNextSave = false;

  @override
  Future<void> save(Grant grant) async {
    if (failNextSave) {
      throw PlatformException(code: 'session_storage', message: 'disk error');
    }
    raw = jsonEncode({'origin': origin, ...grant.toJson()});
  }

  @override
  Future<Grant?> read() async {
    if (raw == null) return null;
    final data = jsonDecode(raw!) as Map<String, dynamic>;
    if (data['origin'] != origin) return null;
    return Grant.fromJson(data);
  }

  @override
  Future<void> clear() async {
    raw = null;
  }
}

class _FakeDriverApi extends DriverApi {
  _FakeDriverApi({required this.profileName, this.onRenew})
    : super(
        DriverApiConfig.parse(
          'https://example.invalid',
          development: false,
          rotatingSession: true,
        ),
      );

  final String profileName;
  final Future<Grant> Function(String refreshToken)? onRenew;
  final List<String> renewCalls = [];
  final List<String> logoutCalls = [];

  @override
  Future<Grant> renovar(String refreshToken) {
    renewCalls.add(refreshToken);
    if (onRenew != null) return onRenew!(refreshToken);
    return Future.value(
      Grant(
        'drv_${'2' * 64}',
        DateTime.now().toUtc().add(const Duration(minutes: 5)),
        refreshToken: 'rfr_${'3' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );
  }

  @override
  Future<
    ({
      String nome,
      bool emailVerificado,
      bool celularVerificado,
      DriverApproval approval,
    })
  >
  perfil(String token) async => (
    nome: profileName,
    emailVerificado: true,
    celularVerificado: true,
    approval: DriverApproval.pending,
  );

  @override
  Future<void> logout(String token) async {
    logoutCalls.add(token);
  }
}

void main() {
  testWidgets('restauração com acesso expirado renova e preserva sessão', (
    t,
  ) async {
    final api = _FakeDriverApi(profileName: 'Motorista Teste');
    final store = _FakeMemoryStore(api.config.base.toString());
    await store.save(
      Grant(
        'drv_${'0' * 64}',
        DateTime.now().toUtc().subtract(const Duration(minutes: 1)),
        refreshToken: 'rfr_${'1' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );

    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();

    expect(api.renewCalls, ['rfr_${'1' * 64}']);
    expect(find.text('Motorista Teste'), findsOneWidget);
    final persisted = await store.read();
    expect(persisted?.token, 'drv_${'2' * 64}');
    expect(persisted?.refreshToken, 'rfr_${'3' * 64}');
    expect(persisted?.refreshPending, isFalse);
  });

  testWidgets('solicitações concorrentes compartilham uma única renovação', (
    t,
  ) async {
    final renewCompleter = Completer<Grant>();
    final api = _FakeDriverApi(
      profileName: 'Motorista Concorrente',
      onRenew: (_) => renewCompleter.future,
    );
    final store = _FakeMemoryStore(api.config.base.toString());
    await store.save(
      Grant(
        'drv_${'a' * 64}',
        DateTime.now().toUtc().add(const Duration(seconds: 10)),
        refreshToken: 'rfr_${'b' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );

    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pump();
    t.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
    await t.pump();
    renewCompleter.complete(
      Grant(
        'drv_${'c' * 64}',
        DateTime.now().toUtc().add(const Duration(minutes: 5)),
        refreshToken: 'rfr_${'d' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );
    await t.pumpAndSettle();

    expect(api.renewCalls, hasLength(1));
    expect(find.text('Motorista Concorrente'), findsOneWidget);
  });

  testWidgets(
    'falha incerta na renovação bloqueia reuso após reinicialização',
    (t) async {
      final api = _FakeDriverApi(
        profileName: 'Motorista Incerto',
        onRenew: (_) =>
            Future.error(const DriverFailure('Sem conexão com o servidor.')),
      );
      final store = _FakeMemoryStore(api.config.base.toString());
      await store.save(
        Grant(
          'drv_${'a' * 64}',
          DateTime.now().toUtc().add(const Duration(seconds: 20)),
          refreshToken: 'rfr_${'b' * 64}',
          refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
        ),
      );

      await t.pumpWidget(
        MaterialApp(
          theme: driverTheme,
          home: DriverSession(api: api, store: store),
        ),
      );
      await t.pump(const Duration(milliseconds: 50));
      expect(api.renewCalls, hasLength(1));
      final persisted = await store.read();
      expect(persisted?.refreshPending, isTrue);

      // Simula reinicialização completa com o mesmo armazenamento.
      await t.pumpWidget(const SizedBox());
      await t.pumpWidget(
        MaterialApp(
          theme: driverTheme,
          home: DriverSession(api: api, store: store),
        ),
      );
      await t.pump(const Duration(milliseconds: 50));
      expect(api.renewCalls, hasLength(1));
    },
  );

  testWidgets('falha de armazenamento impede envio da renovação', (t) async {
    final api = _FakeDriverApi(profileName: 'Motorista Disco');
    final store = _FakeMemoryStore(api.config.base.toString());
    await store.save(
      Grant(
        'drv_${'a' * 64}',
        DateTime.now().toUtc().add(const Duration(seconds: 15)),
        refreshToken: 'rfr_${'b' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );
    store.failNextSave = true;

    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pump(const Duration(milliseconds: 50));

    expect(api.renewCalls, isEmpty);
    expect(
      find.text('Não foi possível acessar o armazenamento protegido.'),
      findsOneWidget,
    );
  });

  testWidgets('HTTP 429/503 na renovação não causa logout indevido', (t) async {
    final api = _FakeDriverApi(
      profileName: 'Motorista 503',
      onRenew: (_) => Future.error(
        const DriverFailure(
          'Sessão persistente indisponível no servidor.',
          503,
        ),
      ),
    );
    final store = _FakeMemoryStore(api.config.base.toString());
    await store.save(
      Grant(
        'drv_${'a' * 64}',
        DateTime.now().toUtc().add(const Duration(seconds: 15)),
        refreshToken: 'rfr_${'b' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );

    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();

    expect(find.text('Motorista 503'), findsOneWidget);
    final persisted = await store.read();
    expect(persisted, isNotNull);
    expect(persisted?.refreshPending, isFalse);
  });

  testWidgets('HTTP 401 na renovação encerra sessão definitivamente', (
    t,
  ) async {
    final api = _FakeDriverApi(
      profileName: 'Motorista Revogado',
      onRenew: (_) => Future.error(
        const DriverFailure('Sessão encerrada. Entre novamente.', 401),
      ),
    );
    final store = _FakeMemoryStore(api.config.base.toString());
    await store.save(
      Grant(
        'drv_${'a' * 64}',
        DateTime.now().toUtc().subtract(const Duration(minutes: 1)),
        refreshToken: 'rfr_${'b' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );

    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();

    expect(await store.read(), isNull);
    expect(find.text('Motorista Revogado'), findsNothing);
  });

  testWidgets('logout concorrente descarta renovação tardia', (t) async {
    final renewCompleter = Completer<Grant>();
    final api = _FakeDriverApi(
      profileName: 'Motorista Logout',
      onRenew: (_) => renewCompleter.future,
    );
    final store = _FakeMemoryStore(api.config.base.toString());
    await store.save(
      Grant(
        'drv_${'a' * 64}',
        DateTime.now().toUtc().add(const Duration(seconds: 45)),
        refreshToken: 'rfr_${'b' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );

    await t.pumpWidget(
      MaterialApp(
        theme: driverTheme,
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pump(const Duration(milliseconds: 50));
    expect(find.text('Motorista Logout'), findsOneWidget);

    await t.pump(const Duration(seconds: 25));
    expect(api.renewCalls, hasLength(1));
    await t.tap(find.text('Sair'));
    await t.pump();
    renewCompleter.complete(
      Grant(
        'drv_${'f' * 64}',
        DateTime.now().toUtc().add(const Duration(minutes: 5)),
        refreshToken: 'rfr_${'e' * 64}',
        refreshExpires: DateTime.now().toUtc().add(const Duration(days: 7)),
      ),
    );
    await t.pumpAndSettle();

    expect(await store.read(), isNull);
    expect(find.text('Motorista Logout'), findsNothing);
  });
}
