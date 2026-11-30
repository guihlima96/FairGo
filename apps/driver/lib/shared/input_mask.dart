import 'package:flutter/services.dart';

class DigitMask extends TextInputFormatter {
  DigitMask(this.pattern, {this.plate = false});
  final bool plate;
  final String pattern;
  @override
  TextEditingValue formatEditUpdate(
    TextEditingValue oldValue,
    TextEditingValue newValue,
  ) {
    if (oldValue.text == newValue.text) return newValue;
    final separators = plate ? RegExp('[^A-Za-z0-9]') : RegExp(r'\D');
    var raw = plate
        ? newValue.text.replaceAllMapped(
            RegExp('[a-z]'),
            (m) => m[0]!.toUpperCase(),
          )
        : newValue.text;
    var selection = newValue.selection;
    // Backspace/Delete on punctuation must also remove the adjacent digit.
    if (oldValue.selection.isValid &&
        oldValue.selection.isCollapsed &&
        selection.isCollapsed &&
        selection.isValid &&
        raw.length + 1 == oldValue.text.length &&
        raw.replaceAll(separators, '') ==
            oldValue.text.replaceAll(separators, '')) {
      final caret = selection.extentOffset;
      final backward = oldValue.selection.extentOffset > caret;
      var index = backward ? caret - 1 : caret;
      while (index >= 0 &&
          index < raw.length &&
          separators.hasMatch(raw[index])) {
        index += backward ? -1 : 1;
      }
      if (index >= 0 && index < raw.length) {
        raw = raw.replaceRange(index, index + 1, '');
        selection = TextSelection.collapsed(offset: backward ? index : caret);
      }
    }
    final digits = raw.replaceAll(separators, '');
    final out = StringBuffer();
    final offsets = [0];
    var i = 0;
    for (final char in pattern.split('')) {
      if (i == digits.length) break;
      if (char == '#') {
        out.write(digits[i++]);
        offsets.add(out.length);
      } else {
        out.write(char);
      }
    }
    int offset(int position) {
      if (position < 0) return out.length;
      final left = raw
          .substring(0, position.clamp(0, raw.length))
          .replaceAll(separators, '')
          .length;
      return offsets[left.clamp(0, i)];
    }

    return TextEditingValue(
      text: out.toString(),
      selection: TextSelection(
        baseOffset: offset(selection.baseOffset),
        extentOffset: offset(selection.extentOffset),
        affinity: selection.affinity,
        isDirectional: selection.isDirectional,
      ),
    );
  }
}
