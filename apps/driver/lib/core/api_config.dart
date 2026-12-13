import 'package:flutter/foundation.dart';

/// Origem do backend. O catálogo de recursos deste cliente é exclusivo do Driver.
class DriverApiConfig {
  const DriverApiConfig._(this.base, {this.rotatingSession = false});
  final Uri? base;
  final bool rotatingSession;

  factory DriverApiConfig.fromEnvironment() => DriverApiConfig.parse(
    const String.fromEnvironment('FAIRGO_API_ORIGIN'),
    development: kDebugMode,
    rotatingSession: const bool.fromEnvironment('FAIRGO_ROTATING_SESSION'),
  );

  factory DriverApiConfig.parse(
    String value, {
    required bool development,
    bool rotatingSession = false,
  }) {
    if (value.isEmpty) {
      return DriverApiConfig._(null, rotatingSession: rotatingSession);
    }
    final uri = Uri.tryParse(value);
    if (uri == null ||
        !uri.hasAuthority ||
        uri.host.isEmpty ||
        uri.authority.contains('@') ||
        uri.hasQuery ||
        uri.hasFragment ||
        (uri.path.isNotEmpty && uri.path != '/')) {
      throw const FormatException('Informe somente a origem da API Driver.');
    }
    final usb =
        development &&
        uri.scheme == 'http' &&
        uri.host == '127.0.0.1' &&
        uri.port == 8080;
    if (uri.scheme != 'https' && !usb) {
      throw const FormatException(
        'A API exige HTTPS fora do desenvolvimento por USB.',
      );
    }
    return DriverApiConfig._(
      uri.resolve('/api/driver/'),
      rotatingSession: rotatingSession,
    );
  }

  Uri? get perfil => base?.resolve('me');
}
