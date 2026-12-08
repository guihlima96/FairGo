import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void simulateAndroidMap(WidgetTester tester, {void Function(int id)? created}) {
  final messenger = tester.binding.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
    call,
  ) async {
    if (call.method == 'create') {
      expect(call.arguments['hybrid'], true);
      created?.call(call.arguments['id'] as int);
      return null;
    }
    if (call.method == 'resize') {
      return {
        'width': call.arguments['width'],
        'height': call.arguments['height'],
      };
    }
    return null;
  });
  addTearDown(
    () =>
        messenger.setMockMethodCallHandler(SystemChannels.platform_views, null),
  );
}
