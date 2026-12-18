import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

import '../../core/driver_api.dart';
import '../../core/session_store.dart';

class _Rotation {
  final result = Completer<Grant?>();
  Grant? issued;
}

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
  bool previouslyApproved = false;
  bool needsRefresh = false;
  bool refreshAwaitingRecovery = false;
  int _profileRequest = 0;
  int _backoffStep = 0;
  int _activeRunId = 0;

  Grant? grant;
  Timer? _timer;
  Timer? _recoveryTimer;
  _Rotation? _refreshInFlight;
  Future<void> _serialQueue = Future.value();

  bool get approved => approval == DriverApproval.approved;
  bool get canAccessCentral => approved || previouslyApproved;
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
    final remaining = g.refreshExpires!.difference(now);
    final delay = _backoffSchedule[_backoffStep];
    if (_backoffStep < _backoffSchedule.length - 1) _backoffStep++;
    _recoveryTimer = scheduleTimer(remaining < delay ? remaining : delay, () {
      if (!active(version) || grant != g || !refreshAwaitingRecovery) return;
      unawaited(_recover(version));
    });
  }

  Future<void> _recover(int version) async {
    final next = await refreshSession();
    if (!active(version) || next == null || grant != next) return;
    if (name == null || needsRefresh) {
      try {
        await updateProfile(next, initial: name == null);
      } on DriverFailure catch (error) {
        if (!active(version)) return;
        notice = error.message;
        _notify();
      }
    }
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
    _refreshInFlight = null;
    final version = generation;
    _cancelTimers();
    _profileRequest++;
    needsRefresh = false;
    refreshAwaitingRecovery = false;
    _backoffStep = 0;
    name = null;
    grant = null;
    approval = null;
    previouslyApproved = false;
    if (message != null) notice = message;
    onSessionCleared?.call();
    _notify();

    await _serialize(() async {
      try {
        await store.clear();
      } catch (_) {
        var invalidated = false;
        try {
          await store.invalidate();
          invalidated = true;
        } catch (_) {
          // O aparelho também recusou a substituição do conteúdo.
        }
        if (active(version)) {
          notice = invalidated
              ? 'Sessão local invalidada, mas não foi possível limpar o arquivo.'
              : 'Não foi possível confirmar a invalidação local. A sessão pode ser restaurada.';
          _notify();
        }
      }
    });
  }

  Future<void> restore() async {
    if (disposed) return;
    _cancelTimers();
    final version = ++generation;
    _refreshInFlight = null;
    Grant? saved;
    try {
      saved = await _serialize(() => store.read());
    } on FormatException {
      if (!active(version)) return;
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
    if (existing != null) {
      final version = generation;
      final result = await existing.result.future;
      return active(version) && result == grant ? result : null;
    }

    final current = grant;
    if (disposed || current == null || !current.isRotating) return null;
    if (current.refreshUncertain) return null;

    final now = clock();
    if (!current.refreshExpires!.isAfter(now)) {
      await forget(message: 'Sessão expirada. Entre novamente.');
      return null;
    }

    final flight = _Rotation();
    final completer = flight.result;
    _refreshInFlight = flight;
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
      if (!markedSaved && active(version)) {
        refreshAwaitingRecovery = true;
        _scheduleRecovery(current, version);
      }
      if (!markedSaved || !active(version)) {
        completer.complete(null);
        return null;
      }

      if (!current.refreshExpires!.isAfter(clock())) {
        await forget(message: 'Sessão expirada. Entre novamente.');
        return null;
      }
      final next = await api.renovar(current.refreshToken!);
      flight.issued = next;
      if (!active(version)) {
        completer.complete(null);
        return null;
      }

      await _serialize(() async {
        if (!active(version)) return;
        try {
          await store.save(next);
          if (!active(version)) return;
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
        completer.complete(null);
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
      } else if (current.expires.isAfter(clock())) {
        grant = current.withRefreshUncertain(true);
        refreshAwaitingRecovery = false;
        notice = 'Não foi possível confirmar a renovação da sessão.';
        _scheduleTimer(grant!);
        _notify();
      } else {
        await forget(message: 'Renovação sem confirmação. Entre novamente.');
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
      if (identical(_refreshInFlight, flight)) {
        _refreshInFlight = null;
      }
    }
  }

  Future<void> updateProfile(Grant saved, {bool initial = false}) async {
    final version = generation;
    if (saved != grant) return;
    final request = ++_profileRequest;
    bool isCurrent() => active(version) && request == _profileRequest;

    Future<void> fetchWith(Grant activeGrant) async {
      final profile = await api.perfil(activeGrant.token);
      if (!isCurrent()) return;
      final nextPreviouslyApproved =
          profile.approval == DriverApproval.approved ||
          api.lastPreviouslyApproved;
      final nextCanAccessCentral =
          profile.approval == DriverApproval.approved ||
          previouslyApproved ||
          nextPreviouslyApproved;
      final changed = canAccessCentral != nextCanAccessCentral;
      name = profile.nome;
      verified = profile.emailVerificado;
      phoneVerified = profile.celularVerificado;
      approval = profile.approval;
      previouslyApproved = previouslyApproved || nextPreviouslyApproved;
      needsRefresh = false;
      onProfileLoaded?.call(initial, changed);
      _notify();
    }

    try {
      final token = await ensureValidToken();
      if (!isCurrent()) return;
      if (token == null || grant?.token != token) {
        needsRefresh = true;
        _notify();
        return;
      }
      saved = grant!;
      await fetchWith(saved);
    } on DriverFailure catch (error) {
      if (!isCurrent()) return;
      if (error.status == 401) {
        final nextToken = await handleUnauthorized(saved.token, version);
        if (!isCurrent()) return;
        if (nextToken != null && grant != null) {
          if (grant?.token != nextToken) return;
          try {
            await fetchWith(grant!);
          } on DriverFailure catch (retry) {
            if (!isCurrent()) return;
            if (retry.status == 401 && grant?.token == nextToken) {
              await forget(message: 'Sessão encerrada. Entre novamente.');
              return;
            }
            rethrow;
          }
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

  Future<String?> handleUnauthorized(String failedToken, int version) async {
    if (!active(version)) return null;
    final current = grant;
    if (current == null) return null;
    if (current.token != failedToken) return null;
    if (refreshAwaitingRecovery) return null;
    if (current.isRotating &&
        !current.refreshUncertain &&
        current.refreshExpires!.isAfter(clock())) {
      final refreshed = await refreshSession();
      return active(version) && refreshed == grant ? refreshed?.token : null;
    }
    await forget(message: 'Sessão encerrada. Entre novamente.');
    return null;
  }

  Future<String?> ensureValidToken() async {
    final version = generation;
    final current = grant;
    if (!active(version) || current == null) return null;
    if (isRefreshing ||
        (!current.expires.isAfter(clock()) &&
            current.isRotating &&
            !current.refreshUncertain &&
            !refreshAwaitingRecovery)) {
      await refreshSession();
    }
    if (!active(version)) return null;
    final valid = grant;
    if (valid == null || !valid.expires.isAfter(clock())) return null;
    return valid.token;
  }

  Future<T> authorized<T>(int version, Future<T> Function(String) send) async {
    const unavailable = DriverFailure(
      'Sessão indisponível. Consulte novamente.',
    );
    if (!active(version)) throw unavailable;
    final token = await ensureValidToken();
    if (!active(version) ||
        token == null ||
        grant?.token != token ||
        !grant!.expires.isAfter(clock())) {
      throw unavailable;
    }
    try {
      final response = await send(token);
      if (!active(version)) throw unavailable;
      return response;
    } on DriverFailure catch (error) {
      if (!active(version)) throw unavailable;
      if (error.status != 401) rethrow;
      await handleUnauthorized(token, version);
      // Não encaminhar o 401 antigo ao callback da tela reconstruída.
      throw unavailable;
    }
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
    if (refreshAwaitingRecovery) {
      if (!current.refreshExpires!.isAfter(clock())) expire();
      return;
    }
    if (needsRefreshSoon(current, clock())) {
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
    if (disposed || busy) return;
    if (id.isEmpty || password.isEmpty) {
      notice = 'Informe seu identificador e sua senha.';
      _notify();
      return;
    }
    generation++;
    _refreshInFlight = null;
    final version = generation;
    _cancelTimers();
    _profileRequest++;
    grant = null;
    name = null;
    approval = null;
    previouslyApproved = false;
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
    if (disposed || grant == null) return;
    final current = grant!;
    final inFlight = _refreshInFlight;
    final runId = ++_activeRunId;
    busy = true;
    notice = null;
    final clearing = forget();
    final version = generation;
    Future<bool> revoke(String token) async {
      try {
        await api.logout(token);
        return true;
      } catch (_) {
        return false;
      }
    }

    try {
      final remote = revoke(current.token);
      await clearing;
      var confirmed = await remote;
      if (inFlight != null) {
        await inFlight.result.future;
        final rotated = inFlight.issued;
        if (rotated != null && rotated.token != current.token) {
          confirmed = await revoke(rotated.token) || confirmed;
        }
      }
      if (!confirmed && active(version)) {
        notice = [
          ?notice,
          'A revogação no servidor não pôde ser confirmada.',
        ].join(' ');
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
