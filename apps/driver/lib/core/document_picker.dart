import 'package:flutter/services.dart';

import 'driver_api.dart';

typedef SelectedDocument = ({String name, Uint8List bytes});

Future<SelectedDocument?> pickDocument({
  bool camera = false,
  bool jpegOnly = false,
}) async {
  try {
    final result = await const MethodChannel('br.fairgo.driver/pdf')
        .invokeMapMethod<String, dynamic>(
          camera ? 'camera' : 'personal',
          jpegOnly,
        );
    if (result == null) return null;
    final bytes = result['bytes'] as Uint8List;
    final jpeg =
        bytes.length >= 3 &&
        bytes[0] == 255 &&
        bytes[1] == 216 &&
        bytes[2] == 255;
    final pdf =
        bytes.length >= 5 && String.fromCharCodes(bytes.take(5)) == '%PDF-';
    if (bytes.length > 4194304 || !(jpeg || (pdf && !jpegOnly))) {
      throw const DriverFailure('Confira o formato e o limite de 4 MiB.');
    }
    return (name: result['nome'] as String, bytes: bytes);
  } on PlatformException catch (error) {
    throw DriverFailure(
      error.code == 'size'
          ? 'O limite é 4 MiB.'
          : 'Não foi possível obter o arquivo.',
    );
  }
}
