import 'package:material_ui/material_ui.dart';

const navy = Color(0xff14233e);
const background = Color(0xff101a2c);
const electricBlue = Color(0xff1854df);

const accentBlue = Color(0xff679bff);
const outline = Color(0xffb9c6da);
const controlRadius = 14.0;
const pageInset = 24.0;
const contentWidth = 600.0;

final driverTheme = ThemeData(
  useMaterial3: true,
  scaffoldBackgroundColor: background,
  colorScheme: const ColorScheme.dark(
    primary: accentBlue,
    onPrimary: background,
    outline: outline,
    surface: background,
    onSurface: Colors.white,
  ),
  fontFamily: 'Roboto',
  textTheme: const TextTheme(
    displaySmall: TextStyle(
      color: Colors.white,
      fontSize: 40,
      fontWeight: FontWeight.w700,
      letterSpacing: -1.6,
    ),
    titleLarge: TextStyle(color: Colors.white, fontWeight: FontWeight.w600),
  ),
  inputDecorationTheme: InputDecorationThemeData(
    filled: true,
    fillColor: navy,
    border: OutlineInputBorder(
      borderRadius: BorderRadius.circular(controlRadius),
    ),
    enabledBorder: OutlineInputBorder(
      borderRadius: BorderRadius.circular(controlRadius),
      borderSide: const BorderSide(color: outline),
    ),
    focusedBorder: OutlineInputBorder(
      borderRadius: BorderRadius.circular(controlRadius),
      borderSide: const BorderSide(color: accentBlue, width: 2),
    ),
    errorMaxLines: 3,
  ),
  cardTheme: CardThemeData(
    color: navy,
    elevation: 0,
    margin: const EdgeInsets.only(bottom: 12),
    clipBehavior: Clip.antiAlias,
    shape: RoundedRectangleBorder(
      borderRadius: BorderRadius.circular(controlRadius),
    ),
  ),
  appBarTheme: const AppBarTheme(
    backgroundColor: background,
    foregroundColor: Colors.white,
  ),
  filledButtonTheme: FilledButtonThemeData(
    style: FilledButton.styleFrom(
      backgroundColor: electricBlue,
      foregroundColor: Colors.white,
      minimumSize: const Size.fromHeight(54),
      textStyle: const TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(controlRadius),
      ),
    ),
  ),
  outlinedButtonTheme: OutlinedButtonThemeData(
    style: OutlinedButton.styleFrom(
      minimumSize: const Size.fromHeight(54),
      foregroundColor: Colors.white,
      side: const BorderSide(color: outline),
      textStyle: const TextStyle(fontSize: 17, fontWeight: FontWeight.w600),
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(controlRadius),
      ),
    ),
  ),
);
