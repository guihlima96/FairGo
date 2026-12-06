import 'package:material_ui/material_ui.dart';

/// O atalho de mês permite chegar à data sem percorrer mês a mês.
/// O seletor Material oferece a grade de anos e o modo de digitação pt-BR.
Future<DateTime?> pickDriverDate(
  BuildContext context,
  DateTime? current,
) async {
  final initial = current ?? DateTime.now();
  final month = await showDialog<int>(
    context: context,
    builder: (context) => SimpleDialog(
      title: const Text('Mês de validade'),
      children: [
        Wrap(
          alignment: WrapAlignment.center,
          children: [
            for (var month = 1; month <= 12; month++)
              SizedBox(
                width: 116,
                child: TextButton(
                  onPressed: () => Navigator.pop(context, month),
                  child: Text(
                    MaterialLocalizations.of(context)
                        .formatMonthYear(DateTime(initial.year, month))
                        .split(' ')
                        .first,
                  ),
                ),
              ),
          ],
        ),
        SimpleDialogOption(
          onPressed: () => Navigator.pop(context, 0),
          child: const Text('Digitar data'),
        ),
        SimpleDialogOption(
          onPressed: () => Navigator.pop(context),
          child: const Text('Cancelar'),
        ),
      ],
    ),
  );
  if (month == null || !context.mounted) return null;
  final target = month == 0
      ? initial
      : DateTime(
          initial.year,
          month,
          initial.day.clamp(1, DateUtils.getDaysInMonth(initial.year, month)),
        );
  return showDatePicker(
    context: context,
    initialDate: DateUtils.clampDate(target, DateTime(1900), DateTime(2200)),
    initialEntryMode: month == 0
        ? DatePickerEntryMode.input
        : DatePickerEntryMode.calendar,
    initialDatePickerMode: current == null && month != 0
        ? DatePickerMode.year
        : DatePickerMode.day,
    firstDate: DateTime(1900),
    lastDate: DateTime(2200),
    fieldHintText: 'DD/MM/AAAA',
    confirmText: 'Confirmar',
    cancelText: 'Cancelar',
    helpText: 'Validade do documento',
  );
}
