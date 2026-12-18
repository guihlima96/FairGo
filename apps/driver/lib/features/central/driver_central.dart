import 'package:material_ui/material_ui.dart';

import '../../core/driver_location.dart';
import '../../shared/driver_mark.dart';
import 'driver_map.dart';

class DriverCentral extends StatefulWidget {
  const DriverCentral({
    super.key,
    required this.profile,
    required this.vehicles,
    required this.logout,
    this.locationService,
    this.regularizing = false,
  });
  final VoidCallback profile, vehicles, logout;
  final DriverLocation? locationService;
  final bool regularizing;

  @override
  State<DriverCentral> createState() => _DriverCentralState();
}

class _DriverCentralState extends State<DriverCentral> {
  String? _unavailableNotice;

  void _announceUnavailable(String message) {
    setState(() => _unavailableNotice = message);
  }

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final dark = theme.brightness == Brightness.dark;
    final compactHeight = MediaQuery.sizeOf(context).height < 500;
    final headerBg = dark ? const Color(0xff091727) : const Color(0xfff7f9fc);
    final sheetBg = dark ? const Color(0xff152030) : Colors.white;
    final border = dark ? const Color(0xff2c3b52) : const Color(0xffdce3ee);
    final ink = theme.colorScheme.onSurface;
    final muted = dark ? const Color(0xff9aa8bc) : const Color(0xff526075);
    final blue = dark ? const Color(0xff006cff) : const Color(0xff0051e9);

    return Scaffold(
      backgroundColor: theme.scaffoldBackgroundColor,
      body: Column(
        children: [
          Material(
            color: headerBg,
            child: SafeArea(
              bottom: false,
              child: Container(
                decoration: BoxDecoration(
                  border: Border(bottom: BorderSide(color: border)),
                ),
                padding: EdgeInsets.fromLTRB(
                  16,
                  compactHeight ? 6 : 10,
                  12,
                  compactHeight ? 6 : 10,
                ),
                child: Row(
                  children: [
                    Expanded(
                      child: Align(
                        alignment: Alignment.centerLeft,
                        child: FittedBox(
                          fit: BoxFit.scaleDown,
                          alignment: Alignment.centerLeft,
                          child: ConstrainedBox(
                            constraints: const BoxConstraints(maxWidth: 265),
                            child: const LoginBrand(),
                          ),
                        ),
                      ),
                    ),
                    const SizedBox(width: 8),
                    _HeaderIcon(
                      tooltip: 'Destino',
                      icon: Icons.search,
                      color: ink,
                      border: border,
                      bg: dark ? const Color(0xff1c293b) : Colors.white,
                      onPressed: () => _announceUnavailable(
                        'Definição de destino ainda indisponível nesta etapa.',
                      ),
                    ),
                    const SizedBox(width: 8),
                    _HeaderIcon(
                      tooltip: 'Notificações',
                      icon: Icons.notifications_none,
                      color: ink,
                      border: border,
                      bg: dark ? const Color(0xff1c293b) : Colors.white,
                      onPressed: () => _announceUnavailable(
                        'Notificações ainda indisponíveis nesta etapa.',
                      ),
                    ),
                  ],
                ),
              ),
            ),
          ),
          Expanded(
            child: DriverMap(
              floatingControls: true,
              locationService: widget.locationService,
              leftControl: Material(
                color: dark ? const Color(0xff1c293b) : Colors.white,
                shape: CircleBorder(side: BorderSide(color: border)),
                elevation: 3,
                child: IconButton(
                  tooltip: 'Emergência',
                  constraints: const BoxConstraints.tightFor(
                    width: 48,
                    height: 48,
                  ),
                  icon: Icon(
                    Icons.health_and_safety_outlined,
                    color: dark
                        ? const Color(0xffff8a80)
                        : const Color(0xffc62828),
                  ),
                  onPressed: () => _announceUnavailable(
                    'Área de emergência ainda indisponível nesta etapa.',
                  ),
                ),
              ),
            ),
          ),
          Container(
            width: double.infinity,
            decoration: BoxDecoration(
              color: sheetBg,
              borderRadius: const BorderRadius.vertical(
                top: Radius.circular(24),
              ),
              border: Border(top: BorderSide(color: border)),
              boxShadow: dark
                  ? null
                  : [
                      BoxShadow(
                        color: Colors.black.withValues(alpha: 0.08),
                        blurRadius: 14,
                        offset: const Offset(0, -4),
                      ),
                    ],
            ),
            padding: EdgeInsets.fromLTRB(
              20,
              compactHeight ? 10 : 18,
              20,
              compactHeight ? 8 : 14,
            ),
            child: Column(
              mainAxisSize: MainAxisSize.min,
              crossAxisAlignment: CrossAxisAlignment.stretch,
              children: [
                Row(
                  children: [
                    Container(
                      width: 10,
                      height: 10,
                      decoration: BoxDecoration(
                        color: dark
                            ? const Color(0xff6b7788)
                            : const Color(0xffa0a9b5),
                        shape: BoxShape.circle,
                      ),
                    ),
                    const SizedBox(width: 10),
                    Expanded(
                      child: Text(
                        widget.regularizing
                            ? 'Você está offline · Regularização pendente'
                            : 'Você está offline',
                        style: theme.textTheme.titleMedium?.copyWith(
                          color: ink,
                          fontWeight: FontWeight.w700,
                          fontSize: 18,
                        ),
                      ),
                    ),
                  ],
                ),
                if (widget.regularizing) ...[
                  const SizedBox(height: 6),
                  Text(
                    'Documentação em análise. Corridas e disponibilidade online seguem bloqueadas até a aprovação.',
                    style: theme.textTheme.bodySmall?.copyWith(color: muted),
                  ),
                ],
                SizedBox(height: compactHeight ? 8 : 14),
                FilledButton.icon(
                  style: FilledButton.styleFrom(
                    backgroundColor: blue,
                    foregroundColor: Colors.white,
                    minimumSize: Size.fromHeight(compactHeight ? 44 : 54),
                    shape: RoundedRectangleBorder(
                      borderRadius: BorderRadius.circular(28),
                    ),
                    textStyle: const TextStyle(
                      fontSize: 18,
                      fontWeight: FontWeight.w700,
                    ),
                  ),
                  onPressed: () => _announceUnavailable(
                    widget.regularizing
                        ? 'Regularize seus documentos para habilitar disponibilidade online.'
                        : 'Disponibilidade online ainda indisponível nesta etapa.',
                  ),
                  icon: const Icon(Icons.directions_car_filled_outlined),
                  label: const Text('Ficar online'),
                ),
                if (_unavailableNotice != null) ...[
                  const SizedBox(height: 10),
                  Semantics(
                    liveRegion: true,
                    child: Text(
                      _unavailableNotice!,
                      textAlign: TextAlign.center,
                      style: theme.textTheme.bodySmall?.copyWith(color: muted),
                    ),
                  ),
                ],
              ],
            ),
          ),
          Material(
            color: sheetBg,
            child: SafeArea(
              top: false,
              child: Container(
                decoration: BoxDecoration(
                  border: Border(top: BorderSide(color: border)),
                ),
                padding: const EdgeInsets.only(top: 6, bottom: 4),
                child: Row(
                  children: [
                    _NavTab(
                      label: 'Mapa',
                      icon: Icons.location_on,
                      active: true,
                      activeColor: blue,
                      inactiveColor: muted,
                      onTap: () => setState(() => _unavailableNotice = null),
                    ),
                    _NavTab(
                      label: 'Ganhos',
                      icon: Icons.bar_chart_rounded,
                      active: false,
                      activeColor: blue,
                      inactiveColor: muted,
                      onTap: () => _announceUnavailable(
                        'Ganhos ainda indisponíveis nesta etapa.',
                      ),
                    ),
                    _NavTab(
                      label: 'Conta',
                      icon: Icons.person_outline,
                      active: false,
                      activeColor: blue,
                      inactiveColor: muted,
                      onTap: widget.profile,
                    ),
                  ],
                ),
              ),
            ),
          ),
        ],
      ),
    );
  }
}

class _HeaderIcon extends StatelessWidget {
  const _HeaderIcon({
    required this.tooltip,
    required this.icon,
    required this.color,
    required this.border,
    required this.bg,
    required this.onPressed,
  });
  final String tooltip;
  final IconData icon;
  final Color color, border, bg;
  final VoidCallback onPressed;

  @override
  Widget build(BuildContext context) => Material(
    color: bg,
    shape: CircleBorder(side: BorderSide(color: border)),
    child: IconButton(
      tooltip: tooltip,
      constraints: const BoxConstraints.tightFor(width: 44, height: 44),
      icon: Icon(icon, color: color, size: 22),
      onPressed: onPressed,
    ),
  );
}

class _NavTab extends StatelessWidget {
  const _NavTab({
    required this.label,
    required this.icon,
    required this.active,
    required this.activeColor,
    required this.inactiveColor,
    required this.onTap,
  });
  final String label;
  final IconData icon;
  final bool active;
  final Color activeColor, inactiveColor;
  final VoidCallback onTap;

  @override
  Widget build(BuildContext context) {
    final color = active ? activeColor : inactiveColor;
    return Expanded(
      child: InkWell(
        onTap: onTap,
        child: Padding(
          padding: const EdgeInsets.symmetric(vertical: 4),
          child: Column(
            mainAxisSize: MainAxisSize.min,
            children: [
              Icon(icon, color: color, size: 24),
              const SizedBox(height: 2),
              Text(
                label,
                style: TextStyle(
                  color: color,
                  fontSize: 12,
                  fontWeight: active ? FontWeight.w700 : FontWeight.w500,
                ),
              ),
              const SizedBox(height: 4),
              Container(
                width: 48,
                height: 3,
                decoration: BoxDecoration(
                  color: active ? activeColor : Colors.transparent,
                  borderRadius: BorderRadius.circular(2),
                ),
              ),
            ],
          ),
        ),
      ),
    );
  }
}
