import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import '../../core/driver_api.dart';
import '../../core/session_store.dart';

class SessionController extends ChangeNotifier {
  SessionController({
    required this.api,
    required this.store,
    this.clock = DateTime.now,
    this.scheduleTimer = Timer.new,
    this.onProfileLoaded,
    this.onSessionCleared,
  });

  static const Duration refreshLead = Duration(seconds: 30);
  static const List<Duration> _backoffSchedule = [
    Duration(seconds: 5),
    Duration(seconds: 15),
    Duration(seconds: 30),
  ];

  final DriverApi api;
  final SessionStore store;
  final DateTime Function() clock;
  final Timer Function(Duration, void Function()) scheduleTimer;
  final void Function(bool initial, bool approvalChanged)? onProfileLoaded;
  final VoidCallback? onSessionCleared;

  int generation = 0;
  bool disposed = false;
  bool busy = true;
  String? notice;
  String? name;
  bool verified = false;
  bool phoneVerified = false;
  DriverApproval? approval;
  bool needsRefresh = false;
  bool refreshAwaitingRecovery = false;
  int _profileRequest = 0;
  int _backoffStep = 0;
  int _activeRunId = 0;

  Grant? grant;
  Timer? _timer;
  Timer? _recoveryTimer;
  Completer<Grant?>? _refreshInFlight;
  Future<void> _serialQueue = Future.value();

  bool get approved => approval == DriverApproval.approved;
  bool get isRefreshing => _refreshInFlight != null;

  bool active(int version) => !disposed && version == generation;

  void _notify() {
    if (!disposed) notifyListeners();
  }

  Future<T> _serialize<T>(Future<T> Function() action) {
    final completer = Completer<T>();
    _serialQueue = _serialQueue.then((_) async {
      try {
        completer.complete(await action());
      } catch (error, stack) {
        completer.completeError(error, stack);
      }
    });
    return completer.future;
  }

  bool needsRefreshSoon(Grant g, DateTime now) {
    if (!g.isRotating || g.refreshUncertain) return false;
    if (!g.refreshExpires!.isAfter(now)) return false;
    return g.expires.difference(now) <= refreshLead;
  }

  void _cancelTimers() {
    _timer?.cancel();
    _timer = null;
    _recoveryTimer?.cancel();
    _recoveryTimer = null;
  }

  void _scheduleTimer(Grant g) {
    _timer?.cancel();
    _timer = null;
    final now = clock();
    final remaining = g.expires.difference(now);
    if (remaining <= Duration.zero) {
      if (g.isRotating &&
          !g.refreshUncertain &&
          g.refreshExpires!.isAfter(now)) {
        if (!refreshAwaitingRecovery) {
          _timer = scheduleTimer(
            Duration.zero,
            () => unawaited(refreshSession()),
          );
        }
      } else {
        _timer = scheduleTimer(Duration.zero, expire);
      }
      return;
    }
    if (g.isRotating && !g.refreshUncertain && g.refreshExpires!.isAfter(now)) {
      if (!refreshAwaitingRecovery) {
        final delay = remaining - refreshLead;
        if (delay > Duration.zero) {
          _timer = scheduleTimer(delay, () => unawaited(refreshSession()));
          return;
        }
      }
    }
    _timer = scheduleTimer(remaining, expire);
  }

  void _scheduleRecovery(Grant g, int version) {
    _recoveryTimer?.cancel();
    _recoveryTimer = null;
    final now = clock();
    if (!g.isRotating || !g.refreshExpires!.isAfter(now)) return;
    final index = _backoffStep.clamp(0, _backoffSchedule.length - 1);
    final delay = _backoffSchedule[index];
    if (_backoffStep < _backoffSchedule.length - 1) _backoffStep++;
    _recoveryTimer = scheduleTimer(delay, () {
      if (!active(version) || grant == null || !refreshAwaitingRecovery) return;
      unawaited(refreshSession());
    });
  }

  Future<void> run(Future<void> Function() action) async {
    final version = generation;
    final runId = ++_activeRunId;
    busy = true;
    notice = null;
    _notify();
    try {
      await action();
    } on DriverFailure catch (error) {
      if (active(version)) notice = error.message;
    } on PlatformException {
      if (active(version)) {
        notice = 'Não foi possível acessar o armazenamento protegido.';
      }
    } catch (_) {
      if (active(version)) {
        notice = 'Não foi possível concluir o acesso. Tente novamente.';
      }
    } finally {
      if (!disposed && runId == _activeRunId) {
        busy = false;
        _notify();
      }
    }
  }

  Future<void> forget({String? message}) async {
    generation++;
    final version = generation;
    _cancelTimers();
    _profileRequest++;
    needsRefresh = false;
    refreshAwaitingRecovery = false;
    _backoffStep = 0;
    name = null;
    grant = null;
    approval = null;
    if (message != null) notice = message;
    onSessionCleared?.call();
    _notify();

    await _serialize(() async {
      try {
        await store.clear();
      } on PlatformException {
        if (active(version)) {
          notice = 'Você saiu deste aparelho, mas não foi possível limpar o armazenamento protegido.';
          _notify();
        }
      }
    });
  }

  Future<void> restore() async {
    final version = ++generation;
    Grant? saved;
    try {
      saved = await _serialize(() => store.read());
    } on FormatException {
      await _serialize(() async {
        try {
          await store.clear();
        } on PlatformException {
          // Ignora erro de limpeza em leitura corrompida.
        }
      });
      return;
    }
    if (!active(version) || saved == null) return;

    if (saved.refreshUncertain) {
      if (!saved.expires.isAfter(clock())) {
        await forget(
          message: 'Não foi possível confirmar a renovação da sessão. Entre novamente.',
        );
        throw const DriverFailure(
          'Não foi possível confirmar a renovação da sessão. Entre novamente.',
        );
      }
      grant = saved;
      await _identify(saved, version);
      return;
    }

    if (saved.isRotating && needsRefreshSoon(saved, clock())) {
      grant = saved;
      final refreshed = await refreshSession();
      if (!active(version)) return;
      if (refreshed != null) {
        await _identify(refreshed, version);
        return;
      }
      if (grant == null) {
        throw DriverFailure(notice ?? 'Sessão expirada. Entre novamente.');
      }
      if (grant!.expires.isAfter(clock())) {
        await _identify(grant!, version);
      }
      return;
    }

    await _identify(saved, version);
  }

  Future<void> _identify(Grant target, int version) async {
    if (!active(version)) return;
    if (target.expires.isAfter(clock())) {
      grant = target;
      await updateProfile(target, initial: true);
      if (!active(version)) return;
      final current = grant;
      if (current == null) {
        throw DriverFailure(notice ?? 'Sessão expirada. Entre novamente.');
      }
      final remaining = current.expires.difference(clock());
      if (remaining > Duration.zero) {
        _scheduleTimer(current);
        return;
      }
    }
    await forget(message: 'Sessão expirada. Entre novamente.');
    throw const DriverFailure('Sessão expirada. Entre novamente.');
  }

  Future<Grant?> refreshSession() async {
    final existing = _refreshInFlight;
    if (existing != null) return existing.future;

    final current = grant;
    if (current == null || !current.isRotating) return null;
    if (current.refreshUncertain) return null;

    final now = clock();
    if (!current.refreshExpires!.isAfter(now)) {
      await forget(message: 'Sessão expirada. Entre novamente.');
      return null;
    }

    final completer = Completer<Grant?>();
    _refreshInFlight = completer;
    final version = generation;

    try {
      final marked = current.withRefreshUncertain(true);
      final markedSaved = await _serialize(() async {
        if (!active(version)) return false;
        try {
          await store.save(marked);
          return true;
        } on PlatformException {
          if (active(version)) {
            notice = 'Não foi possível acessar o armazenamento protegido.';
            needsRefresh = true;
            _notify();
          }
          return false;
        }
      });
      if (!markedSaved || !active(version)) {
        completer.complete(null);
        return null;
      }

      final next = await api.renovar(current.refreshToken!);
      if (!active(version)) {
        completer.complete(next);
        return null;
      }

      await _serialize(() async {
        if (!active(version)) return;
        try {
          await store.save(next);
          grant = next;
          refreshAwaitingRecovery = false;
          _backoffStep = 0;
          notice = null;
          _scheduleTimer(next);
          _notify();
        } on PlatformException {
          if (active(version)) {
            grant = next;
            refreshAwaitingRecovery = false;
            _backoffStep = 0;
            notice =
                'Não foi possível salvar a sessão renovada neste aparelho.';
            _scheduleTimer(next);
            _notify();
          }
        }
      });
      if (!active(version)) {
        completer.complete(next);
        return null;
      }
      completer.complete(next);
      return next;
    } on DriverFailure catch (error) {
      if (!active(version)) {
        completer.complete(null);
        return null;
      }
      if (error.status == 401) {
        await forget(message: 'Sessão encerrada. Entre novamente.');
      } else if (error.status == 429 || error.status == 503) {
        final restored = current.withRefreshUncertain(false);
        await _serialize(() async {
          if (!active(version)) return;
          try {
            await store.save(restored);
          } on PlatformException {
            // Mantém o estado recuperável em memória se a gravação auxiliar falhar.
          }
          if (!active(version)) return;
          grant = restored;
          refreshAwaitingRecovery = true;
          needsRefresh = true;
          notice = error.status == 429
              ? 'Muitas solicitações de renovação. Aguarde antes de tentar novamente.'
              : 'Renovação de sessão temporariamente indisponível. Tente novamente.';
          _scheduleRecovery(restored, version);
          if (restored.expires.isAfter(clock())) {
            _scheduleTimer(restored);
          }
          _notify();
        });
      } else {
        await _serialize(() async {
          if (!active(version)) return;
          if (current.expires.isAfter(clock())) {
            grant = current.withRefreshUncertain(true);
            refreshAwaitingRecovery = false;
            notice = 'Não foi possível confirmar a renovação da sessão.';
            _scheduleTimer(grant!);
            _notify();
          } else {
            await forget(
              message: 'Não foi possível confirmar a renovação da sessão. Entre novamente.',
            );
          }
        });
      }
      completer.complete(null);
      return null;
    } catch (_) {
      if (active(version)) {
        if (!current.expires.isAfter(clock())) {
          await forget(
            message: 'Não foi possível confirmar a renovação da sessão. Entre novamente.',
          );
        } else {
          grant = current.withRefreshUncertain(true);
          _scheduleTimer(grant!);
          _notify();
        }
      }
      completer.complete(null);
      return null;
    } finally {
      if (!completer.isCompleted) {
        completer.complete(null);
      }
      if (identical(_refreshInFlight, completer)) {
        _refreshInFlight = null;
      }
    }
  }

  Future<void> updateProfile(Grant saved, {bool initial = false}) async {
    final version = generation;
    final request = ++_profileRequest;
    bool isCurrent() => active(version) && request == _profileRequest;

    Future<void> fetchWith(Grant activeGrant) async {
      final profile = await api.perfil(activeGrant.token);
      if (!isCurrent()) return;
      final changed = approved != (profile.approval == DriverApproval.approved);
      name = profile.nome;
      verified = profile.emailVerificado;
      phoneVerified = profile.celularVerificado;
      approval = profile.approval;
      needsRefresh = false;
      onProfileLoaded?.call(initial, changed);
      _notify();
    }

    try {
      await fetchWith(saved);
    } on DriverFailure catch (error) {
      if (!isCurrent()) return;
      if (error.status == 401) {
        final nextToken = await handleUnauthorized(saved.token);
        if (!isCurrent()) return;
        if (nextToken != null && grant != null) {
          await fetchWith(grant!);
          return;
        }
        if (grant != null) {
          if (!initial) {
            needsRefresh = true;
            _notify();
          }
          return;
        }
      } else if (!initial) {
        needsRefresh = true;
        _notify();
      }
      rethrow;
    }
  }

  Future<String?> handleUnauthorized(String failedToken) async {
    final current = grant;
    if (current == null) return null;
    if (current.token != failedToken) {
      return current.token;
    }
    if (current.isRotating &&
        !current.refreshUncertain &&
        current.refreshExpires!.isAfter(clock())) {
      final refreshed = await refreshSession();
      return refreshed?.token;
    }
    await forget(message: 'Sessão encerrada. Entre novamente.');
    return null;
  }

  Future<String?> ensureValidToken() async {
    final current = grant;
    if (current == null) return null;
    if (isRefreshing) {
      final refreshed = await _refreshInFlight!.future;
      return refreshed?.token ?? grant?.token;
    }
    if (current.isRotating &&
        !current.refreshUncertain &&
        (!current.expires.isAfter(clock()) || refreshAwaitingRecovery)) {
      final refreshed = await refreshSession();
      return refreshed?.token;
    }
    return current.token;
  }

  void expire() {
    if (disposed || grant == null) return;
    if (isRefreshing) return;
    final current = grant!;
    if (current.isRotating &&
        !current.refreshUncertain &&
        current.refreshExpires!.isAfter(clock())) {
      if (!refreshAwaitingRecovery) {
        unawaited(refreshSession());
      }
      return;
    }
    final msg = current.refreshUncertain
        ? 'Não foi possível confirmar a renovação da sessão. Entre novamente.'
        : 'Sessão expirada. Entre novamente.';
    unawaited(run(() => forget(message: msg)));
  }

  void onAppResumed() {
    if (disposed || grant == null || busy || isRefreshing) return;
    final current = grant!;
    if (current.isRotating &&
        !current.refreshUncertain &&
        (refreshAwaitingRecovery || needsRefreshSoon(current, clock()))) {
      unawaited(refreshSession());
    } else if (!current.expires.isAfter(clock())) {
      expire();
    }
  }

  Future<void> login(
    String id,
    String password,
    VoidCallback clearPassword,
  ) async {
    if (busy) return;
    if (id.isEmpty || password.isEmpty) {
      notice = 'Informe seu identificador e sua senha.';
      _notify();
      return;
    }
    generation++;
    final version = generation;
    _cancelTimers();
    _profileRequest++;
    grant = null;
    name = null;
    approval = null;
    needsRefresh = false;
    refreshAwaitingRecovery = false;
    _backoffStep = 0;

    await run(() async {
      final saved = await api.login(id, password);
      if (!active(version)) return;
      clearPassword();
      await _serialize(() async {
        if (!active(version)) return;
        await store.save(saved);
      });
      if (active(version)) await _identify(saved, version);
    });
  }

  Future<void> logout() async {
    if (busy && !isRefreshing) return;
    generation++;
    _cancelTimers();
    final current = grant;
    final inFlight = _refreshInFlight;
    final runId = ++_activeRunId;
    busy = true;
    notice = null;
    _notify();
    try {
      await forget();
      if (current != null) {
        try {
          await api.logout(current.token);
        } on DriverFailure catch (error) {
          if (error.status != 401 && notice == null && !disposed) {
            notice = 'Você saiu deste aparelho. A revogação no servidor não pôde ser confirmada.';
          }
        }
      }
      if (inFlight != null) {
        final rotated = await inFlight.future;
        if (rotated != null && rotated.token != current?.token) {
          try {
            await api.logout(rotated.token);
          } on DriverFailure {
            // Melhor esforço para revogar o par emitido durante o logout concorrente.
          }
        }
      }
    } finally {
      if (!disposed && runId == _activeRunId) {
        busy = false;
        _notify();
      }
    }
  }

  @override
  void dispose() {
    disposed = true;
    _cancelTimers();
    generation++;
    super.dispose();
  }
}
