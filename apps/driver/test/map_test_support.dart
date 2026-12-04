import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';

void simulateAndroidMap(WidgetTester tester) {
  final messenger = tester.binding.defaultBinaryMessenger;
  messenger.setMockMethodCallHandler(SystemChannels.platform_views, (
    call,
  ) async {
    if (call.method == 'create') return 1;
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
