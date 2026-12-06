/// Datas civis dos documentos, independentes de horário e fuso.
abstract final class DriverDate {
  static String display(DateTime date) =>
      '${_two(date.day)}/${_two(date.month)}/${date.year.toString().padLeft(4, '0')}';
  static String iso(DateTime date) =>
      '${date.year.toString().padLeft(4, '0')}-${_two(date.month)}-${_two(date.day)}';
  static String _two(int value) => value.toString().padLeft(2, '0');
}
