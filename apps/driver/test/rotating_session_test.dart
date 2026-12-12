import 'dart:async';
import 'dart:convert';

import 'package:fairgo_driver/core/api_config.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/core/session_store.dart';
import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/features/access/driver_session.dart';
import 'package:fairgo_driver/features/access/session_controller.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

class _FakeMemoryStore extends SessionStore {
  _FakeMemoryStore(super.origin);
  String? raw;
  bool failNextSave = false;
  bool failClear = false;
  final List<String> ops = [];

  @override
  Future<void> save(Grant grant) async {
    ops.add(
      'save:${grant.token.substring(0, 6)}:uncertain=${grant.refreshUncertain}',
    );
    if (failNextSave) {
      throw PlatformException(code: 'session_storage', message: 'disk error');
    }
    raw = jsonEncode({'origin': origin, ...grant.toJson()});
  }

  @override
  Future<Grant?> read() async {
    ops.add('read');
    if (raw == null) return null;
    final data = jsonDecode(raw!) as Map<String, dynamic>;
    if (data['origin'] != origin) return null;
    return Grant.fromJson(data);
  }

  @override
  Future<void> clear() async {
    ops.add('clear');
    raw = null;
    if (failClear) {
      throw PlatformException(code: 'session_storage', message: 'clear error');
    }
  }
}

class _FakeDriverApi extends DriverApi {
  _FakeDriverApi({required this.profileName, this.onLogin, this.onRenew})
    : super(
        DriverApiConfig.parse(
          'https://example.invalid',
          development: false,
          rotatingSession: true,
        ),
      );

  final String profileName;
  final Future<Grant> Function(String id, String password)? onLogin;
  final Future<Grant> Function(String refreshToken)? onRenew;
  final List<String> renewCalls = [];
  final List<String> logoutCalls = [];

  @override
  Future<Grant> login(String id, String password) {
    if (onLogin != null) return onLogin!(id, password);
    return super.login(id, password);
  }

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
    expect(persisted?.refreshUncertain, isFalse);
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
      expect(persisted?.refreshUncertain, isTrue);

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
    expect(persisted?.refreshUncertain, isFalse);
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

  test('valida formato, prefixo e coerência temporal de Grant rotativo', () {
    final base = DateTime.utc(2026, 12, 12, 12, 0);
    // Token sem prefixo drv_ + 64 hex rejeitado em modo rotativo.
    expect(
      () => Grant.fromJson({
        'token': 'invalido',
        'expiraEm': base.add(const Duration(minutes: 5)).toIso8601String(),
        'renovacao': 'rfr_${'b' * 64}',
        'renovacaoExpiraEm': base
            .add(const Duration(days: 7))
            .toIso8601String(),
      }, requireRotating: true),
      throwsFormatException,
    );
    // Refresh sem prefixo rfr_ + 64 hex rejeitado.
    expect(
      () => Grant.fromJson({
        'token': 'drv_${'a' * 64}',
        'expiraEm': base.add(const Duration(minutes: 5)).toIso8601String(),
        'renovacao': 'rfr_curto',
        'renovacaoExpiraEm': base
            .add(const Duration(days: 7))
            .toIso8601String(),
      }, requireRotating: true),
      throwsFormatException,
    );
    // Coerência temporal: renovacaoExpiraEm anterior a expiraEm rejeitada.
    expect(
      () => Grant.fromJson({
        'token': 'drv_${'a' * 64}',
        'expiraEm': base.add(const Duration(days: 2)).toIso8601String(),
        'renovacao': 'rfr_${'b' * 64}',
        'renovacaoExpiraEm': base
            .add(const Duration(days: 1))
            .toIso8601String(),
      }, requireRotating: true),
      throwsFormatException,
    );
  });

  test(
    'recuperação controlada após 429/503 com acesso expirado e refresh válido',
    () async {
      var now = DateTime.utc(2026, 12, 12, 12, 0);
      final scheduled = <({Duration delay, void Function() callback})>[];
      var attempt = 0;
      final api = _FakeDriverApi(
        profileName: 'Recuperacao',
        onRenew: (_) async {
          attempt++;
          if (attempt == 1) {
            throw const DriverFailure('Limite atingido.', 429);
          }
          return Grant(
            'drv_${'9' * 64}',
            now.add(const Duration(minutes: 5)),
            refreshToken: 'rfr_${'8' * 64}',
            refreshExpires: now.add(const Duration(days: 7)),
          );
        },
      );
      final store = _FakeMemoryStore(api.config.base.toString());
      await store.save(
        Grant(
          'drv_${'1' * 64}',
          now.subtract(const Duration(minutes: 1)), // Acesso já expirado!
          refreshToken: 'rfr_${'2' * 64}',
          refreshExpires: now.add(const Duration(days: 7)),
        ),
      );

      final ctrl = SessionController(
        api: api,
        store: store,
        clock: () => now,
        scheduleTimer: (delay, cb) {
          scheduled.add((delay: delay, callback: cb));
          return Timer(const Duration(days: 1), () {});
        },
      );
      addTearDown(ctrl.dispose);

      await ctrl.run(ctrl.restore);
      // Não deve deslogar em 429 mesmo com acesso expirado; agenda backoff 5s.
      expect(ctrl.grant, isNotNull);
      expect(ctrl.refreshAwaitingRecovery, isTrue);
      expect(ctrl.grant!.refreshUncertain, isFalse);
      expect(
        scheduled.any((t) => t.delay == const Duration(seconds: 5)),
        isTrue,
      );

      // Dispara o timer de recuperação após 5s -> renova com sucesso!
      now = now.add(const Duration(seconds: 5));
      scheduled
          .firstWhere((t) => t.delay == const Duration(seconds: 5))
          .callback();
      await Future<void>.delayed(Duration.zero);
      await Future<void>.delayed(Duration.zero);

      expect(ctrl.grant?.token, 'drv_${'9' * 64}');
      expect(ctrl.refreshAwaitingRecovery, isFalse);
    },
  );

  test(
    'expiração e retomada durante renovação ativa não causam logout',
    () async {
      var now = DateTime.utc(2026, 12, 12, 12, 0);
      final renewCompleter = Completer<Grant>();
      final api = _FakeDriverApi(
        profileName: 'Ativa',
        onRenew: (_) => renewCompleter.future,
      );
      final store = _FakeMemoryStore(api.config.base.toString());
      await store.save(
        Grant(
          'drv_${'1' * 64}',
          now.add(const Duration(seconds: 10)),
          refreshToken: 'rfr_${'2' * 64}',
          refreshExpires: now.add(const Duration(days: 7)),
        ),
      );

      final ctrl = SessionController(
        api: api,
        store: store,
        clock: () => now,
        scheduleTimer: (_, _) => Timer(const Duration(days: 1), () {}),
      );
      addTearDown(ctrl.dispose);

      final restoreFuture = ctrl.run(ctrl.restore);
      await Future<void>.delayed(Duration.zero);
      expect(ctrl.isRefreshing, isTrue);
      // Acesso expira enquanto a renovação ainda está ativa no servidor.
      now = now.add(const Duration(seconds: 20));
      ctrl.expire();
      ctrl.onAppResumed();
      expect(ctrl.grant, isNotNull);

      renewCompleter.complete(
        Grant(
          'drv_${'3' * 64}',
          now.add(const Duration(minutes: 5)),
          refreshToken: 'rfr_${'4' * 64}',
          refreshExpires: now.add(const Duration(days: 7)),
        ),
      );
      await restoreFuture;
      expect(ctrl.grant?.token, 'drv_${'3' * 64}');
      expect(ctrl.isRefreshing, isFalse);
    },
  );

  test(
    'troca de conta isola geração e logout tenta revogar par emitido em voo',
    () async {
      var now = DateTime.utc(2026, 12, 12, 12, 0);
      final renewCompleter = Completer<Grant>();
      final api = _FakeDriverApi(
        profileName: 'Conta A',
        onRenew: (_) => renewCompleter.future,
        onLogin: (id, _) async => Grant(
          'drv_${'7' * 64}',
          now.add(const Duration(minutes: 5)),
          refreshToken: 'rfr_${'8' * 64}',
          refreshExpires: now.add(const Duration(days: 7)),
        ),
      );
      final store = _FakeMemoryStore(api.config.base.toString())
        ..failClear = true;
      await store.save(
        Grant(
          'drv_${'1' * 64}',
          now.add(const Duration(seconds: 10)),
          refreshToken: 'rfr_${'2' * 64}',
          refreshExpires: now.add(const Duration(days: 7)),
        ),
      );

      final ctrl = SessionController(
        api: api,
        store: store,
        clock: () => now,
        scheduleTimer: (_, _) => Timer(const Duration(days: 1), () {}),
      );
      addTearDown(ctrl.dispose);

      unawaited(ctrl.run(ctrl.restore));
      await Future<void>.delayed(Duration.zero);

      // Logout concorrente mesmo com falha em store.clear() limpa estado em memória.
      final logoutFuture = ctrl.logout();
      expect(ctrl.grant, isNull);

      renewCompleter.complete(
        Grant(
          'drv_${'5' * 64}',
          now.add(const Duration(minutes: 5)),
          refreshToken: 'rfr_${'6' * 64}',
          refreshExpires: now.add(const Duration(days: 7)),
        ),
      );
      await logoutFuture;
      expect(ctrl.grant, isNull);
      expect(api.logoutCalls, ['drv_${'1' * 64}', 'drv_${'5' * 64}']);
      expect(ctrl.notice, contains('não foi possível limpar'));

      // Novo login em outra conta usa geração isolada sem reutilizar grant anterior.
      store.failClear = false;
      await ctrl.login('outra@example.invalid', 'segredo', () {});
      expect(ctrl.grant?.token, 'drv_${'7' * 64}');
    },
  );
}
