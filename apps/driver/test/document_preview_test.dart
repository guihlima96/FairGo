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
}
