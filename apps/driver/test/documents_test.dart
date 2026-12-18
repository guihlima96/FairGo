import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:fairgo_driver/core/api_config.dart';
import 'package:fairgo_driver/core/driver_api.dart';
import 'package:fairgo_driver/core/theme.dart';
import 'package:fairgo_driver/features/documents/documents_page.dart';
import 'package:fairgo_driver/shared/document_preview.dart';

class DocumentApi extends DriverApi {
  DocumentApi() : super(DriverApiConfig.parse('', development: true));
  int uploads = 0;
  Uint8List? existingPhoto;
  bool cnhEar = false;
  String? cnhValidity;

  @override
  Future<Uint8List?> downloadPersonalDocument(String token, String type) async {
    if (type == 'FOTO_PERFIL') return existingPhoto;
    return null;
  }

  @override
  Future<Map<String, dynamic>> personalStatus(String token) async => {
    'analise': {
      'situacao': uploads == 0 ? 'REJEITADO' : 'PENDENTE',
      'orientacaoPublica': uploads == 0 ? 'Envie uma cópia legível.' : null,
      'documentoAfetado': 'ANTECEDENTES',
    },
    'documentos': [
      for (final type in labels.keys)
        {
          'tipo': type,
          'obrigatorio': type != 'TOXICOLOGICO',
          'revisaoAtual':
              type == 'ANTECEDENTES' ||
                  (type == 'FOTO_PERFIL' && existingPhoto != null) ||
                  (type == 'CNH' && cnhValidity != null)
              ? 'sintetica'
              : null,
          if (type == 'CNH' && cnhValidity != null) ...{
            'ear': cnhEar,
            'validade': cnhValidity,
          },
        },
    ],
  };
  @override
  Future<void> uploadPersonal(
    String token,
    String type,
    Uint8List bytes, {
    bool? ear,
    String? validity,
  }) async {
    expect(type, 'ANTECEDENTES');
    expect(bytes.take(5), [37, 80, 68, 70, 45]);
    uploads++;
  }
}

void main() {
  for (final brightness in Brightness.values) {
    testWidgets(
      '${brightness.name} · situação, cancelamento da câmera e substituição confirmada',
      (t) async {
        t.platformDispatcher.platformBrightnessTestValue = brightness;
        addTearDown(t.platformDispatcher.clearPlatformBrightnessTestValue);
        final api = DocumentApi();
        final messenger = t.binding.defaultBinaryMessenger;
        const channel = MethodChannel('br.fairgo.driver/pdf');
        messenger.setMockMethodCallHandler(channel, (call) async {
          if (call.method == 'camera') return null;
          expect(call.method, 'personal');
          return {
            'nome': 'Sintético.pdf',
            'bytes': Uint8List.fromList([37, 80, 68, 70, 45]),
          };
        });
        addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
        if (const bool.fromEnvironment('CAPTURA_DOCS')) {
          await t.runAsync(() async {
            final bytes = await File(
              '/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf',
            ).readAsBytes();
            await (FontLoader(
              'Roboto',
            )..addFont(Future.value(ByteData.sublistView(bytes)))).load();
          });
        }
        await t.binding.setSurfaceSize(const Size(400, 800));
        addTearDown(() => t.binding.setSurfaceSize(null));
        await t.pumpWidget(
          MaterialApp(
            theme: driverTheme,
            home: RepaintBoundary(
              key: const Key('docs'),
              child: DocumentsPage(
                api: api,
                token: 'sintetico',
                back: () {},
                expired: () {},
              ),
            ),
          ),
        );
        await t.pumpAndSettle();
        expect(
          Theme.of(t.element(find.text('Meus documentos'))).brightness,
          brightness,
        );
        expect(find.textContaining('Envie uma cópia legível.'), findsOneWidget);
        if (const bool.fromEnvironment('CAPTURA_DOCS')) {
          await expectLater(
            find.byKey(const Key('docs')),
            matchesGoldenFile(
              'capturas/documentos-lista-${brightness.name}.png',
            ),
          );
        }
        Future<void> reveal(String label) async {
          final scroll = t
              .state<ScrollableState>(find.byType(Scrollable))
              .position;
          scroll.jumpTo(0);
          await t.pumpAndSettle();
          await t.scrollUntilVisible(find.text(label), 160);
        }

        await reveal('Facultativo · Ausente');
        expect(find.text('Facultativo · Ausente'), findsOneWidget);
        await reveal('Foto de perfil');
        await t.tap(find.text('Foto de perfil'));
        await t.pumpAndSettle();
        await t.tap(find.text('Abrir câmera'));
        await t.pumpAndSettle();
        expect(find.text('Selecionar arquivo'), findsNothing);
        expect(
          t.widget<FilledButton>(find.byType(FilledButton)).onPressed,
          isNull,
        );
        await reveal('Cancelar');
        await t.tap(find.text('Cancelar'));
        await t.pumpAndSettle();
        await reveal('Antecedentes criminais');
        await t.tap(find.text('Antecedentes criminais'));
        await t.pumpAndSettle();
        await t.tap(find.text('Selecionar arquivo'));
        await t.pumpAndSettle();
        if (const bool.fromEnvironment('CAPTURA_DOCS')) {
          await expectLater(
            find.byKey(const Key('docs')),
            matchesGoldenFile(
              'capturas/documentos-confirmacao-${brightness.name}.png',
            ),
          );
        }
        await reveal('Confirmar envio');
        await t.tap(find.text('Confirmar envio'));
        await t.pumpAndSettle();
        expect(api.uploads, 1);
        expect(find.text('Cadastro pendente'), findsOneWidget);
      },
    );
  }

  testWidgets(
    'recupera EAR e validade da CNH e exibe foto de perfil cadastrada',
    (t) async {
      final api = DocumentApi()
        ..cnhEar = true
        ..cnhValidity = '2030-05-15'
        ..existingPhoto = Uint8List.fromList([0xff, 0xd8, 0xff, 0xd9]);

      await t.pumpWidget(
        MaterialApp(
          theme: driverTheme,
          home: DocumentsPage(
            api: api,
            token: 'fixture',
            back: () {},
            expired: () {},
          ),
        ),
      );
      await t.pumpAndSettle();

      expect(find.textContaining('EAR · Validade: 2030-05-15'), findsOneWidget);
      await t.tap(find.text('CNH definitiva com EAR'));
      await t.pumpAndSettle();
      expect(
        t.widget<CheckboxListTile>(find.byType(CheckboxListTile)).value,
        isTrue,
      );
      expect(find.text('15/05/2030'), findsOneWidget);

      await t.tap(find.text('Cancelar'));
      await t.pumpAndSettle();
      await t.tap(find.text('Foto de perfil'));
      await t.pump();
      await t.pump();
      expect(find.text('Foto de perfil atual cadastrada:'), findsOneWidget);
      expect(find.byType(DocumentPreview), findsOneWidget);
    },
  );
}
