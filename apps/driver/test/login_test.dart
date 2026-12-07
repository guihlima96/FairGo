import 'map_test_support.dart';

import 'dart:async';
import 'dart:io';

import 'package:flutter/services.dart';

import 'package:fairgo_driver/core/api_config.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/core/session_store.dart';
import 'package:fairgo_driver/features/access/login_page.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';

class MemoryStore extends SessionStore {
  MemoryStore() : super('test');
  Grant? value;
  @override
  Future<Grant?> read() async => value;
  @override
  Future<void> clear() async {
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
  @override
  Future<Grant> login(String id, String password) {
    calls++;
    return pending.future;
  }

  @override
  Future<
    ({String nome, bool emailVerificado, bool celularVerificado, bool aprovado})
  >
  perfil(String token) async => (
    nome: 'Motorista de teste',
    emailVerificado: email,
    celularVerificado: phone,
    aprovado: approved,
  );
  @override
  Future<void> logout(String token) async {
    revoked = token;
  }
}

void main() {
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
            home: LoginPage(api: api, store: store),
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
            home: LoginPage(api: api, store: MemoryStore()),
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
      expect(find.byType(LoginPage), findsNothing);
    });
  }
  testWidgets('sessão aprovada abre central e volta do perfil', (t) async {
    simulateAndroidMap(t);
    final api = FakeApi()..approved = true;
    final store = MemoryStore()
      ..value = Grant('teste', DateTime.now().add(const Duration(hours: 1)));
    await t.pumpWidget(
      MaterialApp(
        home: LoginPage(api: api, store: store),
      ),
    );
    await t.pumpAndSettle();
    expect(find.text('Offline'), findsOneWidget);
    await t.tap(find.byTooltip('Perfil'));
    await t.pumpAndSettle();
    expect(find.text('Minha conta'), findsOneWidget);
    await t.tap(find.byTooltip('Voltar'));
    await t.pumpAndSettle();
    await t.tap(find.byTooltip('Sair'));
    await t.pumpAndSettle();
    expect(store.value, isNull);
  });
  testWidgets('protege senha, envia uma vez, identifica e encerra sessão', (
    tester,
  ) async {
    final api = FakeApi();
    final store = MemoryStore();
    await tester.pumpWidget(
      MaterialApp(
        home: LoginPage(api: api, store: store),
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
        home: LoginPage(api: FakeApi(), store: store),
      ),
    );
    await tester.pumpAndSettle();
    expect(find.textContaining('Sessão expirada'), findsOneWidget);
    expect(store.value, isNull);
  });
}
