import 'dart:async';
import 'dart:convert';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:material_ui/material_ui.dart';
import 'package:fairgo_driver/shared/document_preview.dart';

void main() {
  testWidgets(
    'página, substituição, falha e cancelamento usam a seleção atual',
    (t) async {
      const channel = MethodChannel('br.fairgo.driver/preview');
      final first = Uint8List.fromList([37, 80, 68, 70, 45]);
      final second = Uint8List.fromList([255, 216, 255]);
      final calls = <MethodCall>[];
      final delayed = Completer<Object?>();
      final messenger = t.binding.defaultBinaryMessenger;
      messenger.setMockMethodCallHandler(channel, (call) async {
        calls.add(call);
        if (call.method == 'cancel') return null;
        if (call.arguments['bytes'][0] == 255) {
          throw PlatformException(code: 'preview');
        }
        if (call.arguments['page'] == 1) return delayed.future;
        return {
          'pages': 2,
          'image': base64Decode(
            'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNoaGgAAAMEAYFL09IQAAAAAElFTkSuQmCC',
          ),
        };
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));
      Future<void> show(Uint8List bytes) async {
        await t.pumpWidget(
          MaterialApp(
            home: Scaffold(body: DocumentPreview(bytes: bytes)),
          ),
        );
        await t.pump();
      }

      await show(first);
      await t.tap(find.text('Visualizar documento'));
      await t.pump();
      // Image decoding is asynchronous in the engine.
      for (
        var i = 0;
        i < 100 && find.text('Página 1 de 2').evaluate().isEmpty;
        i++
      ) {
        await t.runAsync(
          () => Future<void>.delayed(const Duration(milliseconds: 10)),
        );
        await t.pump();
      }
      expect(find.byType(InteractiveViewer), findsOneWidget);
      expect(calls.first.arguments['bytes'], orderedEquals(first));
      await t.tap(find.byTooltip('Próxima página'));
      await t.pump();
      expect(calls.last.arguments['page'], 1);
      await show(second);
      expect(calls.last.method, 'cancel');
      delayed.complete(null);
      await t.pump();
      expect(find.text('Página 1 de 2'), findsNothing);
      await t.tap(find.text('Visualizar documento'));
      await t.pumpAndSettle();
      expect(calls.last.arguments['bytes'], orderedEquals(second));
      expect(find.textContaining('Prévia indisponível'), findsOneWidget);
      await t.tap(find.text('Fechar prévia'));
      await t.pump();
      expect(find.textContaining('Prévia indisponível'), findsNothing);
    },
  );
  testWidgets(
    'renderizações consecutivas, timeout e reabertura após cancelamento',
    (t) async {
      const channel = MethodChannel('br.fairgo.driver/preview');
      final pdf = Uint8List.fromList([37, 80, 68, 70, 45]);
      final jpeg = Uint8List.fromList([255, 216, 255, 224]);
      final calls = <MethodCall>[];
      var failWithTimeout = false;
      Completer<Object?>? pending;
      final messenger = t.binding.defaultBinaryMessenger;
      final png = base64Decode(
        'iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNoaGgAAAMEAYFL09IQAAAAAElFTkSuQmCC',
      );
      messenger.setMockMethodCallHandler(channel, (call) async {
        calls.add(call);
        if (call.method == 'cancel') {
          pending?.completeError(
            PlatformException(code: 'preview', message: 'Prévia indisponível'),
          );
          pending = null;
          return null;
        }
        if (failWithTimeout) {
          throw PlatformException(
            code: 'preview',
            message: 'Prévia indisponível',
          );
        }
        if (pending != null) return pending!.future;
        final isPdf = (call.arguments['bytes'] as Uint8List)[0] == 37;
        return {'pages': isPdf ? 2 : 1, 'image': png};
      });
      addTearDown(() => messenger.setMockMethodCallHandler(channel, null));

      Future<void> waitForPreview() async {
        for (
          var i = 0;
          i < 100 && find.byType(InteractiveViewer).evaluate().isEmpty;
          i++
        ) {
          await t.runAsync(
            () => Future<void>.delayed(const Duration(milliseconds: 10)),
          );
          await t.pump();
        }
      }

      await t.pumpWidget(
        MaterialApp(
          home: Scaffold(body: DocumentPreview(bytes: pdf)),
        ),
      );
      await t.pump();

      // 1. Renderizações consecutivas (página 1 -> página 2 -> fechar -> reabrir PDF -> trocar para JPEG).
      await t.tap(find.text('Visualizar documento'));
      await t.pump();
      await waitForPreview();
      expect(find.text('Página 1 de 2'), findsOneWidget);

      await t.tap(find.byTooltip('Próxima página'));
      await t.pump();
      await waitForPreview();
      expect(find.text('Página 2 de 2'), findsOneWidget);

      await t.tap(find.text('Fechar prévia'));
      await t.pump();
      expect(find.byType(InteractiveViewer), findsNothing);

      // 2. Cancelamento durante renderização em andamento + nova visualização consecutiva.
      pending = Completer<Object?>();
      await t.tap(find.text('Visualizar documento'));
      await t.pump();
      expect(find.byType(LinearProgressIndicator), findsOneWidget);
      final cancelledId = calls.last.arguments['id'];

      await t.tap(find.text('Fechar prévia'));
      await t.pump();
      expect(calls.last.method, 'cancel');
      expect(calls.last.arguments['id'], cancelledId);

      // 3. Falha por timeout seguida de recuperação em nova tentativa e substituição por JPEG.
      failWithTimeout = true;
      await t.tap(find.text('Visualizar documento'));
      await t.pumpAndSettle();
      expect(find.textContaining('Prévia indisponível'), findsOneWidget);
      await t.tap(find.text('Fechar prévia'));
      await t.pump();

      failWithTimeout = false;
      await t.pumpWidget(
        MaterialApp(
          home: Scaffold(body: DocumentPreview(bytes: jpeg)),
        ),
      );
      await t.pump();
      await t.tap(find.text('Visualizar documento'));
      await t.pump();
      await waitForPreview();
      expect(find.byType(InteractiveViewer), findsOneWidget);
      expect(find.textContaining('Página'), findsNothing);
    },
  );
}
