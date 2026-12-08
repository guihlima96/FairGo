import 'package:material_ui/material_ui.dart';

import '../core/theme.dart';

class DriverMark extends StatelessWidget {
  const DriverMark({super.key});
  @override
  Widget build(BuildContext context) => ExcludeSemantics(
    child: SizedBox.square(
      dimension: 88,
      child: DecoratedBox(
        decoration: BoxDecoration(
          color: navy,
          borderRadius: BorderRadius.circular(23),
        ),
        child: CustomPaint(painter: _MarkPainter()),
      ),
    ),
  );
}

class _MarkPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    canvas.scale(size.width / 88, size.height / 88);
    final stem = Path()
      ..moveTo(20, 64)
      ..lineTo(31, 26)
      ..quadraticBezierTo(32, 22, 38, 22)
      ..lineTo(70, 22)
      ..lineTo(65, 33)
      ..lineTo(42, 33)
      ..lineTo(34, 64)
      ..close();
    canvas.drawPath(stem, Paint()..color = Colors.white);
    final bar = Path()
      ..moveTo(40, 40)
      ..lineTo(61, 40)
      ..lineTo(55, 50)
      ..lineTo(37, 50)
      ..close();
    canvas.drawPath(bar, Paint()..color = accentBlue);
  }

  @override
  bool shouldRepaint(_MarkPainter oldDelegate) => false;
}

class LoginBrand extends StatelessWidget {
  const LoginBrand({super.key}) : vertical = false;
  const LoginBrand.vertical({super.key}) : vertical = true;
  final bool vertical;

  @override
  Widget build(BuildContext context) {
    final scheme = Theme.of(context).colorScheme;
    final dimension = vertical ? 96.0 : 42.0;
    final symbol = Container(
      width: dimension,
      height: dimension,
      decoration: BoxDecoration(
        color: const Color(0xff061838),
        borderRadius: BorderRadius.circular(vertical ? 21 : 9),
        border: scheme.brightness == Brightness.dark
            ? Border.all(color: outline)
            : null,
      ),
      child: CustomPaint(painter: _RibbonPainter()),
    );
    final wordmark = Text.rich(
      TextSpan(
        text: 'Fair',
        children: [
          TextSpan(
            text: 'GO Driver',
            style: TextStyle(
              color: scheme.brightness == Brightness.dark
                  ? const Color(0xff2987ff)
                  : electricBlue,
            ),
          ),
        ],
      ),
      textAlign: vertical ? TextAlign.center : TextAlign.start,
      style: TextStyle(
        color: scheme.onSurface,
        fontSize: vertical ? 40 : 25,
        fontWeight: FontWeight.w800,
        letterSpacing: -1,
      ),
    );
    return Semantics(
      label: 'FairGO Driver',
      child: ExcludeSemantics(
        child: vertical
            ? Column(
                mainAxisSize: MainAxisSize.min,
                children: [symbol, const SizedBox(height: 8), wordmark],
              )
            : Row(
                children: [
                  symbol,
                  const SizedBox(width: 8),
                  Flexible(child: wordmark),
                ],
              ),
      ),
    );
  }
}

class _RibbonPainter extends CustomPainter {
  @override
  void paint(Canvas canvas, Size size) {
    canvas.scale(size.width / 100, size.height / 100);
    final white = Path()
      ..moveTo(28, 85)
      ..lineTo(28, 36)
      ..quadraticBezierTo(28, 28, 35, 26)
      ..lineTo(79, 12)
      ..lineTo(79, 22)
      ..quadraticBezierTo(79, 30, 71, 33)
      ..lineTo(47, 41)
      ..lineTo(47, 72)
      ..quadraticBezierTo(47, 77, 42, 79)
      ..close();
    canvas.drawPath(white, Paint()..color = Colors.white);
    final fold = Path()
      ..moveTo(28, 69)
      ..lineTo(28, 50)
      ..quadraticBezierTo(28, 46, 34, 44)
      ..lineTo(58, 36)
      ..quadraticBezierTo(67, 37, 66, 46)
      ..quadraticBezierTo(66, 53, 60, 56)
      ..lineTo(33, 65)
      ..quadraticBezierTo(28, 66, 28, 69)
      ..close();
    canvas.drawPath(
      fold,
      Paint()
        ..shader = const LinearGradient(
          colors: [Color(0xff7c84ff), Color(0xff006cff)],
        ).createShader(const Rect.fromLTWH(28, 36, 38, 33)),
    );
  }

  @override
  bool shouldRepaint(_RibbonPainter oldDelegate) => false;
}

class DriverPageHeader extends StatelessWidget {
  const DriverPageHeader({super.key, required this.title, required this.back});
  final String title;
  final VoidCallback? back;
  @override
  Widget build(BuildContext context) => Column(
    crossAxisAlignment: CrossAxisAlignment.start,
    children: [
      Row(
        children: [
          IconButton(
            tooltip: 'Voltar',
            onPressed: back,
            icon: const Icon(Icons.arrow_back),
          ),
          const Expanded(child: LoginBrand()),
        ],
      ),
      const SizedBox(height: 20),
      Semantics(
        header: true,
        child: Text(
          title,
          style: Theme.of(context).textTheme.headlineLarge
              ?.copyWith(fontWeight: FontWeight.w800),
        ),
      ),
      const SizedBox(height: 20),
    ],
  );
}
