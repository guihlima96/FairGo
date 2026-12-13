import 'dart:convert';

import 'package:flutter/services.dart';

import 'driver_api.dart';

class SessionStore {
  SessionStore(this.origin);
  final String origin;
  static const channel = MethodChannel('br.fairgo.driver/session');

  Future<void> save(Grant grant) => channel.invokeMethod<void>(
    'save',
    jsonEncode({'origin': origin, ...grant.toJson()}),
  );

  Future<Grant?> read() async {
    final value = await channel.invokeMethod<String>('read');
    if (value == null) return null;
    try {
      final data = jsonDecode(value);
      if (data is! Map<String, dynamic> || data['origin'] != origin) {
        return null;
      }
      return Grant.fromJson(data);
    } on FormatException {
      return null;
    }
  }

  // Substitui o registro cifrado inteiro, sem tokens, se a exclusão falhar.
  Future<void> invalidate() async {
    await channel.invokeMethod<void>(
      'save',
      jsonEncode({'origin': origin, 'invalidada': true}),
    );
    if (await read() != null) {
      throw PlatformException(code: 'session_storage');
    }
  }

  Future<void> clear() => channel.invokeMethod<void>('clear');
}
