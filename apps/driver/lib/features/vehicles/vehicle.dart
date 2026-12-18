class VehicleData {
  const VehicleData(this.year, this.doors, this.air, this.city);
  final int year, doors;
  final bool air;
  final String city;
  Map<String, Object> toJson() => {
    'anoFabricacao': year,
    'portas': doors,
    'arCondicionado': air,
    'municipio': city,
  };
  factory VehicleData.fromJson(Map<String, dynamic> j) => VehicleData(
    j['anoFabricacao'] as int,
    j['portas'] as int,
    j['arCondicionado'] as bool,
    j['municipio'] as String,
  );
  static const Map<String, String> knownMunicipalities = {
    '3549904': 'São José dos Campos - SP',
  };

  static String municipalityLabel(String ibge) {
    final name = knownMunicipalities[ibge];
    return name == null ? 'IBGE $ibge' : '$name ($ibge)';
  }

  static String? validate(
    String year,
    String doors,
    String city,
    int currentYear,
  ) {
    final y = int.tryParse(year), d = int.tryParse(doors);
    if (y == null || y < 1886 || y > currentYear) {
      return 'Confira o ano de fabricação.';
    }
    if (d == null || d < 1 || d > 20) return 'Informe de 1 a 20 portas.';
    if (!RegExp(r'^[0-9]{7}$').hasMatch(city)) {
      return 'Informe os sete dígitos do município.';
    }
    return null;
  }
}

class Vehicle {
  Vehicle(this.id, this.plate, this.status, this.data, this.crlv);
  final String id, plate, status;
  final VehicleData? data;
  final String? crlv;
  static bool validPlate(String plate) =>
      RegExp(r'^[A-Za-z]{3}-?[0-9][A-Za-z0-9][0-9]{2}$').hasMatch(plate);
  static String normalize(String plate) =>
      plate.toUpperCase().replaceAll('-', '');
  static String checkedId(Object? value) {
    if (value is String &&
        RegExp(r'^[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}$')
            .hasMatch(value)) {
      return value;
    }
    throw const FormatException();
  }

  factory Vehicle.fromJson(Map<String, dynamic> j) => Vehicle(
    checkedId(j['id']),
    j['placa'] as String,
    j['situacao'] as String,
    j['dados'] == null
        ? null
        : VehicleData.fromJson(j['dados'] as Map<String, dynamic>),
    j['revisaoCrlv'] as String?,
  );
}
