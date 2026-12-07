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

final driverLightAppearance = _appearanceTheme(Brightness.light);
final driverDarkAppearance = _appearanceTheme(Brightness.dark);

ThemeData driverAppearance(BuildContext context) =>
    MediaQuery.platformBrightnessOf(context) == Brightness.dark
    ? driverDarkAppearance
    : driverLightAppearance;

ThemeData _appearanceTheme(Brightness brightness) {
  final dark = brightness == Brightness.dark;
  final surface = dark ? const Color(0xff091727) : const Color(0xfff3f7fb);
  final ink = dark ? Colors.white : const Color(0xff081d40);
  final blue = dark ? const Color(0xff006cff) : const Color(0xff0051e9);
  final scheme = ColorScheme.fromSeed(seedColor: blue, brightness: brightness)
      .copyWith(
        surface: surface,
        onSurface: ink,
        primary: dark ? const Color(0xff78afff) : blue,
      );
  final border = OutlineInputBorder(borderRadius: BorderRadius.circular(12));
  return ThemeData(
    useMaterial3: true,
    brightness: brightness,
    fontFamily: 'Roboto',
    colorScheme: scheme,
    cardTheme: CardThemeData(
      color: dark ? const Color(0xff1c293b) : Colors.white,
      elevation: 0,
      margin: EdgeInsets.zero,
      clipBehavior: Clip.antiAlias,
      shape: RoundedRectangleBorder(
        borderRadius: BorderRadius.circular(controlRadius),
        side: BorderSide(color: dark ? const Color(0xff405069) : outline),
      ),
    ),
    scaffoldBackgroundColor: surface,
    inputDecorationTheme: InputDecorationThemeData(
      filled: true,
      fillColor: dark ? surface : Colors.white,
      contentPadding: const EdgeInsets.symmetric(horizontal: 16, vertical: 15),
      enabledBorder: border.copyWith(
        borderSide: BorderSide(
          color: dark ? const Color(0xff91a7c4) : const Color(0xff8999b5),
        ),
      ),
      border: border,
      focusedBorder: border.copyWith(
        borderSide: BorderSide(color: scheme.primary, width: 2),
      ),
    ),
    filledButtonTheme: FilledButtonThemeData(
      style: FilledButton.styleFrom(
        minimumSize: const Size.fromHeight(56),
        backgroundColor: blue,
        foregroundColor: Colors.white,
        textStyle: const TextStyle(fontSize: 21, fontWeight: FontWeight.bold),
        shape: RoundedRectangleBorder(
          borderRadius: BorderRadius.circular(controlRadius),
        ),
      ),
    ),
  );
}
