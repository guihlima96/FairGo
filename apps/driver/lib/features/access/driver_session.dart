import 'dart:async';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/driver_api.dart';
import '../../core/session_store.dart';
import '../../core/theme.dart';
import 'login_page.dart';

import 'email_access.dart';
import 'account_page.dart';
import '../central/driver_central.dart';
import '../vehicles/vehicles_page.dart';
import '../documents/documents_page.dart';

enum _Destination {
  central,
  account,
  documents,
  vehiclesFromCentral,
  vehiclesFromAccount,
}

class DriverSession extends StatefulWidget {
  const DriverSession({super.key, required this.api, required this.store});
  final DriverApi api;
  final SessionStore store;
  @override
  State<DriverSession> createState() => _DriverSessionState();
}

class _DriverSessionState extends State<DriverSession>
    with WidgetsBindingObserver {
  int generation = 0;
  bool active(int version) => mounted && version == generation;
  bool busy = true;
  String? notice, name;
  bool verified = false;
  _Destination destination = _Destination.account;
  bool phoneVerified = false;
  DriverApproval? approval;
  bool get approved => approval == DriverApproval.approved;
  bool needsRefresh = false;
  int profileRequest = 0;

  Grant? grant;
  Timer? timer;
  Completer<Grant?>? _refreshInFlight;

  static const Duration _refreshLead = Duration(seconds: 30);

  bool _needsRefreshSoon(Grant g, DateTime now) {
    if (!g.isRotating || g.refreshPending) return false;
    if (!g.refreshExpires!.isAfter(now)) return false;
    return g.expires.difference(now) <= _refreshLead;
  }

  void _scheduleTimer(Grant g) {
    timer?.cancel();
    final now = DateTime.now();
    final remaining = g.expires.difference(now);
    if (remaining <= Duration.zero) {
      if (g.isRotating && !g.refreshPending && g.refreshExpires!.isAfter(now)) {
        timer = Timer(
          Duration.zero,
          () => unawaited(_refreshSession(background: true)),
        );
      } else {
        timer = Timer(Duration.zero, expire);
      }
      return;
    }
    if (g.isRotating && !g.refreshPending && g.refreshExpires!.isAfter(now)) {
      final delay = remaining - _refreshLead;
      if (delay > Duration.zero) {
        timer = Timer(
          delay,
          () => unawaited(_refreshSession(background: true)),
        );
        return;
      }
    }
    timer = Timer(remaining, expire);
  }

  Future<Grant?> _refreshSession({bool background = false}) async {
    final existing = _refreshInFlight;
    if (existing != null) return existing.future;

    final current = grant;
    if (current == null || !current.isRotating) return null;
    if (current.refreshPending) return null;

    final now = DateTime.now();
    if (!current.refreshExpires!.isAfter(now)) {
      await forget();
      if (mounted) {
        setState(() => notice = 'Sessão expirada. Entre novamente.');
      }
      return null;
    }

    final completer = Completer<Grant?>();
    _refreshInFlight = completer;
    final version = generation;

    try {
      final marked = current.withRefreshPending(true);
      try {
        await widget.store.save(marked);
      } on PlatformException {
        if (active(version)) {
          setState(() {
            notice = 'Não foi possível acessar o armazenamento protegido.';
            needsRefresh = true;
          });
        }
        completer.complete(null);
        return null;
      }
      if (!active(version)) {
        completer.complete(null);
        return null;
      }
      grant = marked;

      final next = await widget.api.renovar(current.refreshToken!);
      if (!active(version)) {
        completer.complete(null);
        return null;
      }
      try {
        await widget.store.save(next);
      } on PlatformException {
        if (active(version)) {
          setState(() {
            grant = next;
            _scheduleTimer(next);
            notice =
                'Não foi possível salvar a sessão renovada neste aparelho.';
          });
        }
        completer.complete(next);
        return next;
      }
      if (!active(version)) {
        completer.complete(null);
        return null;
      }
      setState(() {
        grant = next;
        notice = null;
      });
      _scheduleTimer(next);
      completer.complete(next);
      return next;
    } on DriverFailure catch (error) {
      if (!active(version)) {
        completer.complete(null);
        return null;
      }
      if (error.status == 401) {
        await forget();
        if (active(version)) {
          setState(() => notice = 'Sessão encerrada. Entre novamente.');
        }
      } else if (error.status == 429 || error.status == 503) {
        final restored = current.withRefreshPending(false);
        try {
          await widget.store.save(restored);
        } on PlatformException {
          // Mantém o estado em memória se a gravação auxiliar falhar.
        }
        if (!active(version)) {
          completer.complete(null);
          return null;
        }
        setState(() {
          grant = restored;
          needsRefresh = true;
          notice = error.status == 429
              ? 'Muitas solicitações de renovação. Aguarde antes de tentar novamente.'
              : 'Renovação de sessão temporariamente indisponível. Tente novamente.';
        });
        final remaining = restored.expires.difference(DateTime.now());
        if (remaining > Duration.zero) {
          timer?.cancel();
          timer = Timer(remaining, expire);
        }
      } else {
        // Resultado incerto (ex.: falha de rede/timeout após envio): não reutilizar o token.
        if (current.expires.isAfter(DateTime.now())) {
          setState(() {
            grant = current.withRefreshPending(true);
            notice = 'Não foi possível confirmar a renovação da sessão.';
          });
          _scheduleTimer(grant!);
        } else {
          await forget();
          if (active(version)) {
            setState(
              () => notice = 'Não foi possível confirmar a renovação da sessão. Entre novamente.',
            );
          }
        }
      }
      completer.complete(null);
      return null;
    } catch (_) {
      if (active(version)) {
        if (!current.expires.isAfter(DateTime.now())) {
          await forget();
          if (active(version)) {
            setState(
              () => notice = 'Não foi possível confirmar a renovação da sessão. Entre novamente.',
            );
          }
        } else {
          _scheduleTimer(grant ?? current);
        }
      }
      completer.complete(null);
      return null;
    } finally {
      if (identical(_refreshInFlight, completer)) {
        _refreshInFlight = null;
      }
    }
  }

  Future<void> updateProfile(Grant saved, {bool initial = false}) async {
    final version = generation;
    final request = ++profileRequest;
    bool current() => active(version) && request == profileRequest;

    Future<void> fetchWith(Grant activeGrant) async {
      final profile = await widget.api.perfil(activeGrant.token);
      if (!current()) return;
      setState(() {
        final changed =
            approved != (profile.approval == DriverApproval.approved);
        name = profile.nome;
        verified = profile.emailVerificado;
        phoneVerified = profile.celularVerificado;
        approval = profile.approval;
        needsRefresh = false;
        if (initial || changed) {
          destination = approved ? _Destination.central : _Destination.account;
        }
      });
    }

    try {
      await fetchWith(saved);
    } on DriverFailure catch (error) {
      if (!current()) return;
      if (error.status == 401) {
        if (saved.isRotating && !saved.refreshPending) {
          final refreshed = await _refreshSession();
          if (!current()) return;
          if (refreshed != null) {
            await fetchWith(refreshed);
            return;
          }
          if (grant != null) {
            if (!initial) setState(() => needsRefresh = true);
            return;
          }
        }
        await forget();
        if (active(version)) setState(() {});
      } else if (!initial) {
        setState(() => needsRefresh = true);
      }
      rethrow;
    }
  }

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    run(restore);
  }

  Future<void> run(Future<void> Function() action) async {
    final version = generation;
    setState(() {
      busy = true;
      notice = null;
    });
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
      if (active(version)) setState(() => busy = false);
    }
  }

  Future<void> forget() async {
    timer?.cancel();
    profileRequest++;
    needsRefresh = false;
    name = null;
    grant = null;
    approval = null;
    destination = _Destination.account;
    await widget.store.clear();
  }

  Future<void> restore() async {
    final saved = await widget.store.read();
    if (saved == null || !mounted) return;
    if (saved.refreshPending) {
      if (!saved.expires.isAfter(DateTime.now())) {
        await forget();
        throw const DriverFailure(
          'Não foi possível confirmar a renovação da sessão. Entre novamente.',
        );
      }
      await identify(saved);
      return;
    }
    if (saved.isRotating && _needsRefreshSoon(saved, DateTime.now())) {
      grant = saved;
      final refreshed = await _refreshSession();
      if (!mounted) return;
      if (refreshed != null) {
        await identify(refreshed);
        return;
      }
      if (grant == null) {
        throw DriverFailure(notice ?? 'Sessão expirada. Entre novamente.');
      }
      if (grant!.expires.isAfter(DateTime.now())) {
        await identify(grant!);
      }
      return;
    }
    await identify(saved);
  }

  Future<void> identify(Grant saved) async {
    final version = generation;
    if (saved.expires.isAfter(DateTime.now())) {
      await updateProfile(saved, initial: true);
      if (!active(version)) return;
      final activeGrant = grant ?? saved;
      final remaining = activeGrant.expires.difference(DateTime.now());
      if (remaining > Duration.zero) {
        grant = activeGrant;
        _scheduleTimer(activeGrant);
        return;
      }
    }
    await forget();
    throw const DriverFailure('Sessão expirada. Entre novamente.');
  }

  void expire() {
    if (mounted && grant != null) {
      final current = grant!;
      if (current.isRotating &&
          !current.refreshPending &&
          current.refreshExpires!.isAfter(DateTime.now())) {
        unawaited(_refreshSession(background: true));
        return;
      }
      final msg = current.refreshPending
          ? 'Não foi possível confirmar a renovação da sessão. Entre novamente.'
          : 'Sessão expirada. Entre novamente.';
      generation++;
      run(() async {
        await forget();
        notice = msg;
      });
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed && grant != null && !busy) {
      final current = grant!;
      if (current.isRotating &&
          !current.refreshPending &&
          _needsRefreshSoon(current, DateTime.now())) {
        unawaited(_refreshSession(background: true));
      } else if (!current.expires.isAfter(DateTime.now())) {
        expire();
      }
    }
  }

  Future<void> login(
    String id,
    String password,
    VoidCallback clearPassword,
  ) async {
    if (busy) return;
    if (id.isEmpty || password.isEmpty) {
      setState(() => notice = 'Informe seu identificador e sua senha.');
      return;
    }
    await run(() async {
      final saved = await widget.api.login(id, password);
      if (!mounted) return;
      clearPassword();
      await widget.store.save(saved);
      if (mounted) await identify(saved);
    });
  }

  void logout() {
    if (busy) return;
    generation++;
    final current = grant!;
    run(() async {
      await forget();

      try {
        await widget.api.logout(current.token);
      } on DriverFailure catch (error) {
        if (error.status != 401) {
          notice = 'Você saiu deste aparelho. A revogação no servidor não pôde ser confirmada.';
        }
      }
    });
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    timer?.cancel();
    generation++;
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final currentGrant = grant;
    Future<void> unauthorized() async {
      if (currentGrant == null || currentGrant != grant || !mounted) return;
      if (currentGrant.isRotating && !currentGrant.refreshPending) {
        final refreshed = await _refreshSession();
        if (refreshed != null || grant != null) return;
      }
      generation++;
      await run(forget);
    }

    if (destination == _Destination.documents && grant != null) {
      return DocumentsPage(
        api: widget.api,
        token: grant!.token,
        expired: unauthorized,
        back: () {
          final saved = grant;
          setState(() {
            destination = _Destination.account;
            needsRefresh = true;
          });
          if (saved != null) run(() => updateProfile(saved));
        },
      );
    }
    if ((destination == _Destination.vehiclesFromAccount ||
            destination == _Destination.vehiclesFromCentral) &&
        grant != null) {
      return VehiclesPage(
        api: widget.api,
        token: grant!.token,
        back: () => setState(
          () => destination = destination == _Destination.vehiclesFromCentral
              ? _Destination.central
              : _Destination.account,
        ),
        expired: unauthorized,
      );
    }
    if (grant != null && approved && destination == _Destination.central) {
      return DriverCentral(
        profile: () => setState(() => destination = _Destination.account),
        vehicles: () =>
            setState(() => destination = _Destination.vehiclesFromCentral),
        logout: logout,
      );
    }
    return Theme(
      data: driverAppearance(context),
      child: name == null
          ? LoginPage(
              busy: busy,
              notice: notice,
              login: login,
              recover: () async {
                final reset = await Navigator.push<bool>(
                  context,
                  MaterialPageRoute(
                    builder: (_) => RecoveryPage(api: widget.api),
                  ),
                );
                if (reset == true && mounted) {
                  await run(() async {
                    final saved = await widget.store.read();
                    if (saved != null) {
                      try {
                        await widget.api.perfil(saved.token);
                      } on DriverFailure {
                        await forget();
                      }
                    }
                    notice = 'Senha redefinida. Entre com a nova senha.';
                  });
                }
              },
            )
          : PopScope(
              canPop: !busy && !approved && !needsRefresh,
              onPopInvokedWithResult: (popped, _) {
                if (!popped && needsRefresh && !busy) {
                  run(() => updateProfile(currentGrant!));
                } else if (!popped && approved && !busy) {
                  setState(() => destination = _Destination.central);
                }
              },
              child: AccountPage(
                name: name!,
                retryProfile: needsRefresh
                    ? () => run(() => updateProfile(currentGrant!))
                    : null,
                phoneVerified: phoneVerified,
                emailVerified: verified,
                busy: busy,
                notice: notice,
                back: () {
                  if (needsRefresh) {
                    run(() => updateProfile(currentGrant!));
                  } else if (approved) {
                    setState(() => destination = _Destination.central);
                  } else {
                    Navigator.pop(context);
                  }
                },
                documents: () =>
                    setState(() => destination = _Destination.documents),
                vehicles: () => setState(
                  () => destination = _Destination.vehiclesFromAccount,
                ),
                logout: logout,
                verification: VerificationPanel(
                  api: widget.api,
                  token: grant!.token,
                  showStatus: false,
                  expired: unauthorized,
                  refresh: () async {
                    final saved = grant;
                    if (saved == null) return;
                    await updateProfile(saved);
                  },
                ),
              ),
            ),
    );
  }
}
