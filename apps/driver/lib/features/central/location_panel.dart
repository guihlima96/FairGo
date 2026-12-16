import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../core/driver_location.dart';

class LocationPanelController extends ChangeNotifier {
  LocationPanelController({
    this.service = const DriverLocation(),
    this.clock = DateTime.now,
    this.elapsedMs = LocationFix.defaultElapsedMs,
    this.autoExpire = false,
  });

  static const String expiredMessage =
      'Localização expirada. Consulte novamente.';

  final DriverLocation service;
  final DateTime Function() clock;
  final int Function() elapsedMs;
  final bool autoExpire;

  LocationFix? _fix;
  bool _busy = false;
  String _message = '';
  Timer? _expiryTimer;
  bool _disposed = false;

  LocationFix? get fix => _fix;
  bool get busy => _busy;
  String get message => _message;

  bool get hasFreshFix {
    final current = _fix;
    if (current == null) return false;
    return !current.isExpired(now: clock(), elapsedMs: elapsedMs());
  }

  String get displayMessage {
    final current = _fix;
    if (autoExpire &&
        current != null &&
        current.isExpired(now: clock(), elapsedMs: elapsedMs())) {
      return expiredMessage;
    }
    return _message;
  }

  static String messageForOutcome(LocationOutcome outcome) => switch (outcome) {
    LocationFix(:final category) => switch (category) {
      LocationCategory.precise => 'Localização atual obtida.',
      LocationCategory.approximate => 'Localização aproximada obtida.',
      LocationCategory.lowAccuracy => 'Localização obtida com baixa precisão.',
      LocationCategory.lastKnown => 'Última localização conhecida obtida.',
    },
    LocationFailure(:final issue) => switch (issue) {
      LocationIssue.denied => 'Permissão negada. Você pode tentar novamente.',
      LocationIssue.blocked =>
        'Permita a localização nas configurações do aplicativo.',
      LocationIssue.disabled =>
        'Ative a localização do aparelho e tente novamente.',
      LocationIssue.timeout =>
        'Tempo esgotado ao obter localização. Tente novamente.',
      LocationIssue.unavailable => 'Localização indisponível. Tente novamente.',
    },
  };

  Duration? remainingValidity(LocationFix position) {
    final limit = position.defaultMaxAge;
    final recordedMonotonic = position.recordedElapsedMs;
    if (recordedMonotonic != null) {
      final deltaMs = elapsedMs() - recordedMonotonic;
      if (deltaMs < 0) return Duration.zero;
      final remaining =
          limit - Duration(milliseconds: deltaMs + (position.ageMs ?? 0));
      return remaining.isNegative ? Duration.zero : remaining;
    }
    final recordedWall = position.obtainedAt;
    if (recordedWall == null) return null;
    final elapsed = clock().difference(recordedWall);
    if (elapsed.isNegative) return Duration.zero;
    final remaining =
        limit - (elapsed + Duration(milliseconds: position.ageMs ?? 0));
    return remaining.isNegative ? Duration.zero : remaining;
  }

  void _scheduleExpiry(LocationFix position) {
    _expiryTimer?.cancel();
    _expiryTimer = null;
    final remaining = remainingValidity(position);
    if (remaining == null) return;
    _expiryTimer = Timer(remaining + const Duration(milliseconds: 1), () {
      if (!_disposed) {
        expireIfNeeded();
      }
    });
  }

  bool expireIfNeeded() {
    final current = _fix;
    if (current == null) return false;
    if (!current.isExpired(now: clock(), elapsedMs: elapsedMs())) return false;
    _expiryTimer?.cancel();
    _expiryTimer = null;
    _fix = null;
    _message = expiredMessage;
    if (!_disposed) notifyListeners();
    return true;
  }

  Future<LocationOutcome?> locate() async {
    if (_busy) return null;
    _busy = true;
    notifyListeners();
    final outcome = await service.current();
    if (_disposed) return null;
    _busy = false;
    _message = messageForOutcome(outcome);
    if (outcome is LocationFix) {
      _fix = outcome;
      if (autoExpire) _scheduleExpiry(outcome);
    } else {
      _expiryTimer?.cancel();
      _expiryTimer = null;
      _fix = null;
    }
    notifyListeners();
    return outcome;
  }

  @override
  void dispose() {
    _disposed = true;
    _expiryTimer?.cancel();
    _expiryTimer = null;
    if (_busy) unawaited(service.cancel());
    super.dispose();
  }
}

class LocationPanel extends StatefulWidget {
  const LocationPanel({
    super.key,
    this.service = const DriverLocation(),
    this.onFix,
  });
  final DriverLocation service;
  final ValueChanged<LocationFix>? onFix;

  @override
  State<LocationPanel> createState() => _LocationPanelState();
}

class _LocationPanelState extends State<LocationPanel> {
  late LocationPanelController _controller;

  @override
  void initState() {
    super.initState();
    _controller = _createController();
  }

  LocationPanelController _createController() =>
      LocationPanelController(service: widget.service)..addListener(_onChanged);

  void _onChanged() {
    if (mounted) setState(() {});
  }

  @override
  void didUpdateWidget(covariant LocationPanel oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (oldWidget.service != widget.service) {
      _controller
        ..removeListener(_onChanged)
        ..dispose();
      _controller = _createController();
    }
  }

  Future<void> _locate() async {
    final outcome = await _controller.locate();
    if (!mounted) return;
    if (outcome is LocationFix) widget.onFix?.call(outcome);
  }

  @override
  void dispose() {
    _controller
      ..removeListener(_onChanged)
      ..dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final message = _controller.displayMessage;
    final busy = _controller.busy;
    return Padding(
      padding: const EdgeInsets.symmetric(horizontal: 16),
      child: Column(
        mainAxisSize: MainAxisSize.min,
        children: [
          if (message.isNotEmpty)
            Semantics(
              liveRegion: true,
              child: Text(message, textAlign: TextAlign.center),
            ),
          TextButton.icon(
            onPressed: busy ? null : _locate,
            icon: const Icon(Icons.my_location),
            label: Text(
              busy
                  ? 'Localizando…'
                  : message.isEmpty
                  ? 'Obter localização'
                  : 'Consultar novamente',
            ),
          ),
        ],
      ),
    );
  }
}
