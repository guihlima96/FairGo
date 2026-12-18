import 'dart:async';
import 'dart:convert';
import 'dart:io';
import 'dart:math';
import 'dart:typed_data';

import 'api_config.dart';
import '../features/vehicles/vehicle.dart';

class DriverFailure implements Exception {
  const DriverFailure(this.message, [this.status]);
  final String message;
  final int? status;
}

class Grant {
  Grant(
    this.token,
    this.expires, {
    this.refreshToken,
    this.refreshExpires,
    this.refreshUncertain = false,
  });

  static final RegExp _accessPattern = RegExp(r'^drv_[0-9a-f]{64}$');
  static final RegExp _refreshPattern = RegExp(r'^rfr_[0-9a-f]{64}$');
  static final RegExp _whitespaceOrControl = RegExp(r'[\s\x00-\x1F\x7F]');

  final String token;
  final DateTime expires;
  final String? refreshToken;
  final DateTime? refreshExpires;
  final bool refreshUncertain;

  bool get isRotating => refreshToken != null && refreshExpires != null;

  Grant withRefreshUncertain(bool uncertain) => Grant(
    token,
    expires,
    refreshToken: refreshToken,
    refreshExpires: refreshExpires,
    refreshUncertain: uncertain,
  );

  factory Grant.fromJson(
    Map<String, dynamic> json, {
    bool requireRotating = false,
  }) {
    final token = json['token'];
    final expiraEm = json['expiraEm'];
    if (token is! String ||
        token.isEmpty ||
        _whitespaceOrControl.hasMatch(token) ||
        expiraEm is! String) {
      throw const FormatException();
    }
    final expires = DateTime.parse(expiraEm);
    final rawRefresh = json['renovacao'];
    final rawRefreshExp = json['renovacaoExpiraEm'];
    final hasAnyRefresh = rawRefresh != null || rawRefreshExp != null;
    if (requireRotating || hasAnyRefresh) {
      if (rawRefresh is! String ||
          !_refreshPattern.hasMatch(rawRefresh) ||
          !_accessPattern.hasMatch(token) ||
          token == rawRefresh ||
          rawRefreshExp is! String) {
        throw const FormatException();
      }
      final refreshExpires = DateTime.parse(rawRefreshExp);
      if (refreshExpires.isBefore(expires)) {
        throw const FormatException();
      }
      return Grant(
        token,
        expires,
        refreshToken: rawRefresh,
        refreshExpires: refreshExpires,
        refreshUncertain:
            json['renovacaoIncerta'] == true ||
            json['renovacaoPendente'] == true,
      );
    }
    return Grant(token, expires);
  }

  Map<String, Object> toJson() => {
    'token': token,
    'expiraEm': expires.toUtc().toIso8601String(),
    'renovacao': ?refreshToken,
    'renovacaoExpiraEm': ?refreshExpires?.toUtc().toIso8601String(),
    if (refreshUncertain) 'renovacaoIncerta': true,
  };
}

enum DriverApproval { pending, approved, rejected }

class DriverApi {
  DriverApi(
    this.config, {
    this.timeout = const Duration(seconds: 20),
    this.documentTimeout = const Duration(seconds: 45),
  });
  final Duration timeout, documentTimeout;
  final DriverApiConfig config;
  bool crlvAssisted = false;
  bool lastPreviouslyApproved = false;

  Future<Map<String, dynamic>> _request(
    String method,
    String path, {
    int? expected,
    bool readJson = false,
    String? token,
    String? refreshToken,
    Map<String, String>? headers,
    Map<String, Object>? body,
  }) async {
    return await _exchange(
      method,
      path,
      expected: expected,
      readJson: readJson,
      token: token,
      refreshToken: refreshToken,
      headers: headers,
      body: body,
    ) as Map<String, dynamic>;
  }

  Future<Object> _exchange(
    String method,
    String path, {
    Uint8List? pdf,
    bool jpeg = false,
    String? proof,
    String? revision,
    int? expected,
    bool readJson = false,
    bool readBytes = false,
    String? token,
    String? refreshToken,
    Map<String, String>? headers,
    Map<String, Object>? body,
  }) async {
    final base = config.base;
    if (base == null) {
      throw const DriverFailure('Configure a conexão com o FairGo.');
    }
    final random = Random.secure();
    final client = HttpClient();
    Future<Object> send() async {
      final request = await client.openUrl(method, base.resolve(path));
      request.followRedirects = false;
      if (refreshToken != null) {
        request.headers.set(
          HttpHeaders.authorizationHeader,
          'Refresh $refreshToken',
        );
      } else if (token != null) {
        request.headers.set(HttpHeaders.authorizationHeader, 'Bearer $token');
      }
      if (headers != null) {
        headers.forEach(request.headers.set);
      }
      if (pdf != null) {
        final filename = path.startsWith('veiculos/')
            ? (jpeg ? 'crlv.jpg' : 'crlv.pdf')
            : (jpeg ? 'documento.jpg' : 'documento.pdf');
        final boundary =
            'FairGo${base64UrlEncode(List.generate(24, (_) => random.nextInt(256)))}';
        request.headers.set(
          'Content-Type',
          'multipart/form-data; boundary=$boundary',
        );
        if (proof != null) {
          request.headers.set('X-FairGo-Analise', proof);
          request.headers.set('X-FairGo-Revisao', revision!);
        }
        request.add(
          ascii.encode(
            '--$boundary\r\nContent-Disposition: form-data; name="arquivo"; filename="$filename"\r\nContent-Type: ${jpeg ? "image/jpeg" : "application/pdf"}\r\n\r\n',
          ),
        );
        request.add(pdf);
        request.add(ascii.encode('\r\n--$boundary--\r\n'));
      }
      if (body != null) {
        request.headers.contentType = ContentType.json;
        request.add(utf8.encode(jsonEncode(body)));
      }
      final response = await request.close();
      final assisted = response.headers.value('x-fairgo-crlv-assistido');
      if (assisted != null) crlvAssisted = assisted == 'true';
      if (expected != null) {
        if (response.statusCode == expected) {
          if (readBytes) {
            final chunks = await response.toList();
            final total = chunks.fold<int>(0, (sum, c) => sum + c.length);
            if (total > 4 * 1024 * 1024) throw const FormatException();
            final builder = BytesBuilder(copy: false);
            for (final chunk in chunks) {
              builder.add(chunk);
            }
            return builder.takeBytes();
          }
          if (!readJson) return <String, dynamic>{};
          final value = jsonDecode(await utf8.decoder.bind(response).join());
          if (value is List && path == "veiculos" && method == "GET") {
            return value;
          }
          if (value is Map<String, dynamic>) return value;
          throw const FormatException();
        }
        final status = response.statusCode;
        if (pdf != null) {
          if (status == 404 && path == 'veiculos/crlv/analise') {
            crlvAssisted = false;
            throw const DriverFailure(
              'Análise documental indisponível. Use o cadastro manual.',
              404,
            );
          }
          throw DriverFailure(switch (status) {
            401 => 'Sessão encerrada.',
            404 => 'Análise indisponível ou veículo não localizado.',
            409 =>
              'Documento, revisão ou dados divergentes. Consulte o veículo.',
            413 => 'O limite é 4 MiB.',
            422 => 'Documento requer conferência manual.',
            429 => 'Processamento ocupado ou limite de solicitações atingido.',
            504 => 'Tempo de análise excedido.',
            _ => 'Não foi possível confirmar a operação documental.',
          }, status);
        }
        if (path.startsWith('veiculos')) {
          throw DriverFailure(switch (status) {
            400 => 'Revise os dados do veículo.',
            401 => 'Sessão encerrada. Entre novamente.',
            404 => 'Veículo indisponível.',
            409 => 'Não foi possível cadastrar esta placa.',
            422 => 'Cadastro indisponível para esta conta.',
            429 => 'Limite atingido. Aguarde.',
            _ => 'Não foi possível confirmar o resultado.',
          }, status);
        }
        throw DriverFailure(switch (status) {
          400 => 'Dados inválidos, vencidos ou já utilizados.',
          401 => 'Sessão encerrada. Entre novamente.',
          409 => 'E-mail já verificado.',
          429 => 'Limite atingido. Aguarde antes de tentar novamente.',
          503 => 'Serviço de verificação indisponível.',
          _ => 'Não foi possível confirmar o resultado.',
        }, status);
      }
      if (path == 'contas') {
        switch (response.statusCode) {
          case 201:
            final data = jsonDecode(await utf8.decoder.bind(response).join());
            if (data is Map<String, dynamic> &&
                data['situacao'] == 'PENDENTE' &&
                data['id'] is String &&
                RegExp(
                  r'^[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$',
                ).hasMatch(data['id'] as String)) {
              return data;
            }
            throw const FormatException();
          case 400:
            throw const DriverFailure('Revise os dados informados.', 400);
          case 409:
            throw const DriverFailure(
              'Há um conflito com um cadastro existente.',
              409,
            );
          case 429:
            break;
          default:
            throw const FormatException();
        }
      }
      switch (response.statusCode) {
        case 204:
          return <String, dynamic>{};
        case 200:
          return jsonDecode(await utf8.decoder.bind(response).join())
              as Map<String, dynamic>;
        case 400:
        case 401:
          throw DriverFailure(
            token == null && refreshToken == null
                ? 'Identificador ou senha inválidos.'
                : 'Sessão encerrada. Entre novamente.',
            response.statusCode,
          );
        case 429:
          throw const DriverFailure(
            'Limite de tentativas atingido. Aguarde antes de tentar novamente.',
            429,
          );
        case 503:
          if (path == 'sessoes/renovacao' ||
              (path == 'sessoes' && config.rotatingSession)) {
            throw const DriverFailure(
              'Sessão persistente indisponível no servidor.',
              503,
            );
          }
          throw const DriverFailure('Servidor indisponível. Tente novamente.');
        default:
          throw const DriverFailure('Servidor indisponível. Tente novamente.');
      }
    }

    try {
      return await send().timeout(pdf == null ? timeout : documentTimeout);
    } on FormatException {
      if (expected == null) rethrow;
      throw const DriverFailure('Resposta inesperada do servidor.');
    } on IOException {
      throw const DriverFailure(
        'Sem conexão com o servidor. Confira a rede ou o cabo USB.',
      );
    } on TimeoutException {
      throw const DriverFailure(
        'O servidor demorou para responder. Tente novamente.',
      );
    } finally {
      client.close(force: true);
    }
  }

  Future<Map<String, dynamic>> analyzePdf(
    String token,
    Uint8List bytes,
  ) async => await _exchange(
    'POST',
    'veiculos/crlv/analise',
    token: token,
    pdf: bytes,
    expected: 200,
    readJson: true,
  ) as Map<String, dynamic>;
  Future<void> attachManualCrlv(
    String token,
    String vehicleId,
    Uint8List bytes,
  ) async {
    await _exchange(
      'PUT',
      'veiculos/${Vehicle.checkedId(vehicleId)}/crlv',
      token: token,
      pdf: bytes,
      jpeg: bytes.first == 0xff,
      expected: 200,
      readJson: true,
    );
  }

  Future<void> attachPdf(
    String token,
    Vehicle v,
    Uint8List bytes,
    String proof,
  ) async {
    await _exchange(
      'PUT',
      'veiculos/${Vehicle.checkedId(v.id)}/crlv',
      token: token,
      pdf: bytes,
      proof: proof,
      revision: v.crlv ?? 'ausente',
      expected: 200,
      readJson: true,
    );
  }

  Future<Map<String, dynamic>> personalStatus(String token) async {
    final data = await _request(
      'GET',
      'me/situacao',
      token: token,
      expected: 200,
      readJson: true,
    );
    return data['motorista'] as Map<String, dynamic>;
  }

  Future<void> uploadPersonal(
    String token,
    String type,
    Uint8List bytes, {
    bool? ear,
    String? validity,
  }) async {
    final query = <String, String>{
      if (ear != null) 'ear': ear.toString(),
      'validade': ?validity,
    };
    final path = Uri(
      path: 'me/documentos/$type',
      queryParameters: query.isEmpty ? null : query,
    );
    await _exchange(
      'PUT',
      path.toString(),
      token: token,
      pdf: bytes,
      jpeg: bytes.first == 0xff,
      expected: 200,
      readJson: true,
    );
  }

  Future<List<Vehicle>> vehicles(String token) async {
    final result = await _exchange(
      'GET',
      'veiculos',
      token: token,
      expected: 200,
      readJson: true,
    ) as List;
    return [
      for (final item in result) Vehicle.fromJson(item as Map<String, dynamic>),
    ];
  }

  Future<String> createVehicle(String token, String plate) async {
    final result = await _request(
      'POST',
      'veiculos',
      expected: 201,
      readJson: true,
      token: token,
      body: {'placa': Vehicle.normalize(plate)},
    );
    return Vehicle.checkedId(result['id']);
  }

  Future<Vehicle> vehicle(String token, String id) async => Vehicle.fromJson(
    await _request(
      'GET',
      'veiculos/${Vehicle.checkedId(id)}',
      expected: 200,
      readJson: true,
      token: token,
    ),
  );
  Future<void> saveVehicle(String token, String id, VehicleData data) async {
    await _request(
      'PUT',
      'veiculos/${Vehicle.checkedId(id)}/dados',
      expected: 204,
      token: token,
      body: data.toJson(),
    );
  }

  Future<Uint8List?> downloadPersonalDocument(String token, String type) async {
    try {
      final result = await _exchange(
        'GET',
        'me/documentos/$type',
        token: token,
        expected: 200,
        readBytes: true,
      );
      return result is Uint8List ? result : null;
    } on DriverFailure catch (error) {
      if (error.status == 404) return null;
      rethrow;
    }
  }

  Future<Uint8List?> downloadVehicleCrlv(String token, String id) async {
    try {
      final result = await _exchange(
        'GET',
        'veiculos/${Vehicle.checkedId(id)}/crlv',
        token: token,
        expected: 200,
        readBytes: true,
      );
      return result is Uint8List ? result : null;
    } on DriverFailure catch (error) {
      if (error.status == 404) return null;
      rethrow;
    }
  }

  Future<void> removeVehicle(String token, String id) async {
    await _request(
      'DELETE',
      'veiculos/${Vehicle.checkedId(id)}',
      expected: 204,
      token: token,
    );
  }

  Future<String> cadastrar(Map<String, String> dados) async {
    try {
      return (await _request('POST', 'contas', body: dados))['id'] as String;
    } on DriverFailure catch (error) {
      if (error.status != null || config.base == null) rethrow;
    } on IOException {
      // A conexão pode cair após o servidor gravar a conta.
    } on FormatException {
      // Uma resposta incompleta não confirma a criação.
    }
    throw const DriverFailure(
      'Não foi possível confirmar o resultado. Confira a conexão e tente entrar antes de enviar outro cadastro.',
    );
  }

  Future<Grant> login(String id, String password) async {
    final data = await _request(
      'POST',
      'sessoes',
      headers: config.rotatingSession
          ? const {'FairGo-Sessao': 'rotativa'}
          : null,
      body: {'identificador': id, 'senha': password},
    );
    return Grant.fromJson(data, requireRotating: config.rotatingSession);
  }

  Future<Grant> renovar(String refreshToken) async {
    final data = await _request(
      'POST',
      'sessoes/renovacao',
      expected: 200,
      readJson: true,
      refreshToken: refreshToken,
    );
    return Grant.fromJson(data, requireRotating: true);
  }

  Future<
    ({
      String nome,
      bool emailVerificado,
      bool celularVerificado,
      DriverApproval approval,
    })
  >
  perfil(String token) async {
    final data = await _request(
      'GET',
      'me',
      token: token,
      expected: 200,
      readJson: true,
    );
    if (data['nome'] is! String ||
        data['emailVerificado'] is! bool ||
        data['celularVerificado'] is! bool) {
      throw const DriverFailure('Perfil indisponível.');
    }
    lastPreviouslyApproved =
        data['jaAprovado'] == true || data['situacao'] == 'APROVADO';
    return (
      nome: data['nome'] as String,
      approval: switch (data['situacao']) {
        'APROVADO' => DriverApproval.approved,
        'PENDENTE' => DriverApproval.pending,
        'REJEITADO' => DriverApproval.rejected,
        _ => throw const DriverFailure('Perfil indispon\u00edvel.'),
      },
      celularVerificado: data['celularVerificado'] as bool,
      emailVerificado: data['emailVerificado'] as bool,
    );
  }

  static const verificacoes = 'me/verificacoes/EMAIL';
  Future<String> solicitarCodigo(String token) async {
    final data = await _request(
      'POST',
      '$verificacoes/solicitacoes',
      token: token,
      expected: 202,
      readJson: true,
    );
    final id = data['desafio'];
    if (id is! String ||
        !RegExp(r'^[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$')
            .hasMatch(id)) {
      throw const DriverFailure('Desafio não confirmado.');
    }
    return id;
  }

  Future<void> confirmarCodigo(
    String token,
    String desafio,
    String codigo,
  ) async {
    await _request(
      'POST',
      '$verificacoes/confirmacao',
      token: token,
      expected: 204,
      body: {'desafio': desafio, 'codigo': codigo},
    );
  }

  Future<void> recuperar(String email) async {
    await _request(
      'POST',
      'recuperacao',
      expected: 202,
      body: {'email': email},
    );
  }

  Future<void> redefinir(String token, String senha) async {
    await _request(
      'POST',
      'recuperacao/confirmacao',
      expected: 204,
      body: {'token': token, 'novaSenha': senha},
    );
  }

  Future<String> name(String token) async =>
      (await _request('GET', 'me', token: token))['nome'] as String;
  Future<void> logout(String token) async {
    await _request('DELETE', 'sessoes/atual', token: token, expected: 204);
  }
}
