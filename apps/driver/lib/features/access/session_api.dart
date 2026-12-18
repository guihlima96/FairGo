import 'dart:typed_data';

import '../../core/driver_api.dart';
import '../vehicles/vehicle.dart';
import 'session_controller.dart';

/// Vincula os consumidores à conta que abriu a tela, inclusive após rotação.
class SessionApi extends DriverApi {
  SessionApi(this.session, this.version) : super(session.api.config);
  final SessionController session;
  final int version;

  @override
  bool get crlvAssisted => session.api.crlvAssisted;

  Future<T> _send<T>(Future<T> Function(String) call) =>
      session.authorized(version, call);

  @override
  Future<Map<String, dynamic>> personalStatus(String token) =>
      _send(session.api.personalStatus);

  @override
  Future<void> uploadPersonal(
    String token,
    String type,
    Uint8List bytes, {
    bool? ear,
    String? validity,
  }) => _send(
    (t) => session.api.uploadPersonal(
      t,
      type,
      bytes,
      ear: ear,
      validity: validity,
    ),
  );

  @override
  Future<List<Vehicle>> vehicles(String token) => _send(session.api.vehicles);

  @override
  Future<Vehicle> vehicle(String token, String id) =>
      _send((t) => session.api.vehicle(t, id));

  @override
  Future<String> createVehicle(String token, String plate) =>
      _send((t) => session.api.createVehicle(t, plate));

  @override
  Future<void> saveVehicle(String token, String id, VehicleData data) =>
      _send((t) => session.api.saveVehicle(t, id, data));

  @override
  Future<Uint8List?> downloadPersonalDocument(String token, String type) =>
      _send((t) => session.api.downloadPersonalDocument(t, type));

  @override
  Future<Uint8List?> downloadVehicleCrlv(String token, String id) =>
      _send((t) => session.api.downloadVehicleCrlv(t, id));

  @override
  Future<void> removeVehicle(String token, String id) =>
      _send((t) => session.api.removeVehicle(t, id));

  @override
  Future<Map<String, dynamic>> analyzePdf(String token, Uint8List bytes) =>
      _send((t) => session.api.analyzePdf(t, bytes));

  @override
  Future<void> attachManualCrlv(
    String token,
    String vehicleId,
    Uint8List bytes,
  ) => _send((t) => session.api.attachManualCrlv(t, vehicleId, bytes));

  @override
  Future<void> attachPdf(
    String token,
    Vehicle v,
    Uint8List bytes,
    String proof,
  ) => _send((t) => session.api.attachPdf(t, v, bytes, proof));

  @override
  Future<String> solicitarCodigo(String token) =>
      _send(session.api.solicitarCodigo);

  @override
  Future<void> confirmarCodigo(String token, String desafio, String codigo) =>
      _send((t) => session.api.confirmarCodigo(t, desafio, codigo));
}
