import 'map_test_support.dart';

import 'package:fairgo_driver/features/access/account_page.dart';
import 'package:fairgo_driver/features/documents/documents_page.dart';
import 'package:fairgo_driver/features/vehicles/vehicles_page.dart';
import 'package:fairgo_driver/features/central/driver_central.dart';

import 'dart:async';
import 'dart:io';

import 'package:flutter/services.dart';

import 'package:fairgo_driver/core/api_config.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/core/session_store.dart';
import 'package:fairgo_driver/features/access/driver_session.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

class MemoryStore extends SessionStore {
  MemoryStore() : super('test');
  Grant? value;
  Completer<void>? clearing;
  int clears = 0;
  @override
  Future<Grant?> read() async => value;
  @override
  Future<void> clear() async {
    clears++;
    await clearing?.future;
    value = null;
  }

  @override
  Future<void> save(Grant grant) async {
    value = grant;
  }
}

class FakeApi extends DriverApi {
  FakeApi() : super(DriverApiConfig.parse('', development: true));
  final pending = Completer<Grant>();
  int calls = 0;
  bool approved = false;
  bool email = true, phone = false;
  String? revoked;
  Completer<void>? identifying;
  bool rejectProfile = false;
  bool offline = false;
  @override
  Future<Map<String, dynamic>> personalStatus(String token) async => {
    'analise': {'situacao': 'APROVADO'},
    'documentos': [],
  };

  @override
  Future<Grant> login(String id, String password) {
    calls++;
    return pending.future;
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
  perfil(String token) async {
    await identifying?.future;
    if (offline) throw const DriverFailure('Sem conexao.');
    if (rejectProfile) throw const DriverFailure("Sessão revogada.", 401);
    return (
      nome: 'Motorista de teste',
      emailVerificado: email,
      celularVerificado: phone,
      approval: approved ? DriverApproval.approved : DriverApproval.pending,
    );
  }

  @override
  Future<void> logout(String token) async {
    revoked = token;
  }
}

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  test('restauração mantém a origem da API vinculada à credencial', () async {
    String? stored;
    final messenger =
        TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
    messenger.setMockMethodCallHandler(SessionStore.channel, (call) async {
      switch (call.method) {
        case 'save':
          stored = call.arguments as String;
          return null;
        case 'read':
          return stored;
        case 'clear':
          stored = null;
          return null;
        default:
          throw MissingPluginException();
      }
    });
    addTearDown(
      () => messenger.setMockMethodCallHandler(SessionStore.channel, null),
    );
    final store = SessionStore('https://origem.invalid');
    final grant = Grant('sintetico', DateTime.utc(2030));
    await store.save(grant);
    expect(await SessionStore('https://outra.invalid').read(), isNull);
    final restored = await store.read();
    expect(restored?.token, grant.token);
    expect(restored?.expires, grant.expires);
    await store.clear();
    expect(await store.read(), isNull);
  });

  testWidgets(
    'descarte da rota cancela a expiração e preserva a sessão para retomada',
    (t) async {
      final store = MemoryStore()
        ..value = Grant(
          'teste',
          DateTime.now().add(const Duration(minutes: 1)),
        );
      final session = MaterialApp(
        home: DriverSession(api: FakeApi(), store: store),
      );
      await t.pumpWidget(session);
      await t.pumpAndSettle();
      await t.pumpWidget(const SizedBox.shrink());
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.paused);
      t.binding.handleAppLifecycleStateChanged(AppLifecycleState.resumed);
      await t.pump(const Duration(minutes: 2));
      expect(store.value?.token, 'teste');
      expect(t.takeException(), isNull);
    },
  );
  for (final brightness in Brightness.values) {
    testWidgets('Minha conta em modo ${brightness.name}', (t) async {
      t.platformDispatcher.platformBrightnessTestValue = brightness;
      addTearDown(t.platformDispatcher.clearPlatformBrightnessTestValue);
      await t.binding.setSurfaceSize(const Size(360, 720));
      addTearDown(() => t.binding.setSurfaceSize(null));
      const capture = bool.fromEnvironment('CAPTURA_CONTA');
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
      final api = FakeApi()..email = brightness == Brightness.light;
      api.phone = !api.email;
      final store = MemoryStore()
        ..value = Grant('teste', DateTime.now().add(const Duration(hours: 1)));
      final boundary = GlobalKey();
      await t.pumpWidget(
        RepaintBoundary(
          key: boundary,
          child: MaterialApp(
            home: DriverSession(api: api, store: store),
          ),
        ),
      );
      await t.pumpAndSettle();
      expect(
        find.text(
          api.email ? 'E-mail verificado' : 'E-mail pendente de verificação',
        ),
        findsOneWidget,
      );
      expect(
        find.text(
          api.phone ? 'Celular verificado' : 'Celular pendente de verificação',
        ),
        findsOneWidget,
      );
      expect(
        Theme.of(t.element(find.text('Minha conta'))).brightness,
        brightness,
      );
      if (capture) {
        await expectLater(
          find.byKey(boundary),
          matchesGoldenFile('capturas/conta-${brightness.name}.png'),
        );
      }
      await t.tap(find.text('Sair'));
      await t.pumpAndSettle();
      expect(store.value, isNull);
    });
    testWidgets('Entrar em modo ${brightness.name}', (t) async {
      t.platformDispatcher.platformBrightnessTestValue = brightness;
      addTearDown(t.platformDispatcher.clearPlatformBrightnessTestValue);
      await t.binding.setSurfaceSize(const Size(360, 720));
      addTearDown(() => t.binding.setSurfaceSize(null));
      const capture = bool.fromEnvironment('CAPTURA_LOGIN');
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
      final api = FakeApi();
      final boundary = GlobalKey();
      await t.pumpWidget(
        RepaintBoundary(
          key: boundary,
          child: MaterialApp(
            home: DriverSession(api: api, store: MemoryStore()),
          ),
        ),
      );
      await t.pumpAndSettle();
      expect(
        Theme.of(t.element(find.byType(TextField).first)).brightness,
        brightness,
      );
      if (capture) {
        await expectLater(
          find.byKey(boundary),
          matchesGoldenFile('capturas/entrar-${brightness.name}.png'),
        );
      }
      await t.enterText(find.byType(TextField).first, 'teste@example.invalid');
      await t.enterText(find.byType(TextField).last, 'incorreta');
      await t.tap(find.widgetWithText(FilledButton, 'Entrar'));
      api.pending.completeError(const DriverFailure('Credenciais inválidas.'));
      await t.pumpAndSettle();
      expect(find.text('Credenciais inválidas.'), findsOneWidget);
      await t.tap(find.text('Esqueci minha senha'));
      await t.pumpAndSettle();
      expect(find.byType(DriverSession), findsNothing);
    });
  }
  testWidgets('sessão aprovada abre central e volta do perfil', (t) async {
    simulateAndroidMap(t);
    final api = FakeApi()..approved = true;
    final store = MemoryStore()
      ..value = Grant('teste', DateTime.now().add(const Duration(hours: 1)));
    await t.pumpWidget(
      MaterialApp(
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();
    expect(find.text('Você está offline'), findsOneWidget);
    await t.tap(find.text('Conta'));
    await t.pumpAndSettle();
    expect(find.text('Minha conta'), findsOneWidget);
    await t.tap(find.byTooltip('Voltar'));
    await t.pumpAndSettle();
    await t.tap(find.text('Conta'));
    await t.pumpAndSettle();
    await t.tap(find.text('Sair'));
    await t.pumpAndSettle();
    expect(store.value, isNull);
  });
  testWidgets('logout com limpeza pendente atravessa o prazo uma vez', (
    t,
  ) async {
    final api = FakeApi();
    final store = MemoryStore()
      ..value = Grant('teste', DateTime.now().add(const Duration(minutes: 1)))
      ..clearing = Completer<void>();
    await t.pumpWidget(
      MaterialApp(
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();
    await t.ensureVisible(find.text('Sair'));
    await t.tap(find.text('Sair'));
    await t.pump(const Duration(minutes: 2));
    expect(store.clears, 1);
    store.clearing!.complete();
    await t.pumpAndSettle();
    expect(api.revoked, 'teste');
    expect(store.clears, 1);
  });

  testWidgets('retorno documental permite revalidar no mesmo perfil', (
    t,
  ) async {
    simulateAndroidMap(t);
    final api = FakeApi()..approved = true;
    final store = MemoryStore()
      ..value = Grant('teste', DateTime.now().add(const Duration(hours: 1)));
    await t.pumpWidget(
      MaterialApp(
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();
    await t.tap(find.text('Conta'));
    await t.pumpAndSettle();
    await t.ensureVisible(find.text('Meus documentos'));
    await t.tap(find.text('Meus documentos'));
    await t.pumpAndSettle();
    api.offline = true;
    await t.tap(find.byTooltip('Voltar'));
    await t.pumpAndSettle();
    expect(store.value, isNotNull);
    api.offline = false;
    final retry = find.text('Atualizar perfil');
    await t.scrollUntilVisible(retry, 150);
    await t.tap(retry);
    await t.pumpAndSettle();
    expect(find.byType(AccountPage), findsOneWidget);
    expect(retry, findsNothing);
  });

  testWidgets('protege senha, envia uma vez, identifica e encerra sessão', (
    tester,
  ) async {
    final api = FakeApi();
    final store = MemoryStore();
    await tester.pumpWidget(
      MaterialApp(
        home: DriverSession(api: api, store: store),
      ),
    );
    await tester.pumpAndSettle();
    await tester.enterText(
      find.byType(TextField).first,
      'pessoa@example.invalid',
    );
    final field = find.byType(TextField).last;
    expect(tester.widget<TextField>(field).obscureText, isTrue);
    await tester.tap(find.byTooltip('Mostrar senha'));
    await tester.pump();
    expect(tester.widget<TextField>(field).obscureText, isFalse);
    await tester.enterText(field, 'senha fictícia');
    final button = find.widgetWithText(FilledButton, 'Entrar');
    await tester.ensureVisible(button);
    await tester.tap(button);
    await tester.tap(button);
    expect(api.calls, 1);
    api.pending.complete(
      Grant('ficticio', DateTime.now().add(const Duration(hours: 1))),
    );
    await tester.pumpAndSettle();
    expect(find.text('Motorista de teste'), findsOneWidget);
    expect(store.value?.token, 'ficticio');
    await tester.tap(find.text('Sair'));
    await tester.pumpAndSettle();
    expect(api.revoked, 'ficticio');
    expect(store.value, isNull);
    expect(find.byType(TextField), findsNWidgets(2));
  });
  testWidgets('descarta sessão expirada ao reabrir', (tester) async {
    final store = MemoryStore()..value = Grant('antigo', DateTime.utc(2020));
    await tester.pumpWidget(
      MaterialApp(
        home: DriverSession(api: FakeApi(), store: store),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.textContaining('Sessão expirada'), findsOneWidget);
    expect(store.value, isNull);
  });

  testWidgets('restauração revogada limpa a credencial', (t) async {
    final api = FakeApi()..rejectProfile = true;
    final store = MemoryStore()
      ..value = Grant('teste', DateTime.now().add(const Duration(hours: 1)));
    await t.pumpWidget(
      MaterialApp(
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();
    expect(store.value, isNull);
    expect(find.byType(TextField), findsNWidgets(2));
  });

  testWidgets('revalidação documental tardia não reabre a sessão expirada', (
    t,
  ) async {
    final api = FakeApi();
    final store = MemoryStore()
      ..value = Grant('teste', DateTime.now().add(const Duration(minutes: 1)));
    await t.pumpWidget(
      MaterialApp(
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();
    t.widget<AccountPage>(find.byType(AccountPage)).documents();
    await t.pump();
    api.identifying = Completer<void>();
    t.widget<DocumentsPage>(find.byType(DocumentsPage)).back();
    await t.pump(const Duration(minutes: 2));
    await t.pump();
    expect(store.value, isNull);
    api.approved = true;
    api.identifying!.complete();
    await t.pumpAndSettle();
    expect(find.byType(DriverCentral), findsNothing);
    expect(find.byType(TextField), findsNWidgets(2));
  });

  testWidgets('veículos retorna à origem e documentos atualiza a aprovação', (
    t,
  ) async {
    simulateAndroidMap(t);
    final api = FakeApi()..approved = true;
    final store = MemoryStore()
      ..value = Grant('teste', DateTime.now().add(const Duration(hours: 1)));
    await t.pumpWidget(
      MaterialApp(
        home: DriverSession(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();
    t.widget<DriverCentral>(find.byType(DriverCentral)).vehicles();
    await t.pump();
    t.widget<VehiclesPage>(find.byType(VehiclesPage)).back();
    await t.pump();
    t.widget<DriverCentral>(find.byType(DriverCentral)).profile();
    await t.pump();
    t.widget<AccountPage>(find.byType(AccountPage)).vehicles();
    await t.pump();
    t.widget<VehiclesPage>(find.byType(VehiclesPage)).back();
    await t.pump();
    t.widget<AccountPage>(find.byType(AccountPage)).documents();
    await t.pump();
    api.approved = false;
    t.widget<DocumentsPage>(find.byType(DocumentsPage)).back();
    await t.pumpAndSettle();
    expect(find.byType(AccountPage), findsOneWidget);
    // Motorista anteriormente aprovado mantém acesso à central cartográfica durante regularização.
    t.widget<AccountPage>(find.byType(AccountPage)).back();
    await t.pumpAndSettle();
    expect(find.byType(DriverCentral), findsOneWidget);
    expect(
      find.text('Você está offline · Regularização pendente'),
      findsOneWidget,
    );
    t.widget<DriverCentral>(find.byType(DriverCentral)).profile();
    await t.pumpAndSettle();
    t.widget<AccountPage>(find.byType(AccountPage)).documents();
    await t.pump();
    t.widget<DocumentsPage>(find.byType(DocumentsPage)).expired();
    await t.pumpAndSettle();
    expect(store.value, isNull);
    expect(find.byType(TextField), findsNWidgets(2));
  });
}
