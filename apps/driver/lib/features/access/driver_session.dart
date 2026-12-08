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
  bool approved = false;
  Grant? grant;
  Timer? timer;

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
    name = null;
    grant = null;
    approved = false;
    destination = _Destination.account;
    await widget.store.clear();
  }

  Future<void> restore() async {
    final saved = await widget.store.read();
    if (saved != null && mounted) await identify(saved);
  }

  Future<void> identify(Grant saved) async {
    final version = generation;
    if (saved.expires.isAfter(DateTime.now())) {
      try {
        final who = await widget.api.perfil(saved.token);
        if (!active(version)) return;
        final remaining = saved.expires.difference(DateTime.now());
        if (!remaining.isNegative && remaining != Duration.zero) {
          grant = saved;
          name = who.nome;
          verified = who.emailVerificado;
          phoneVerified = who.celularVerificado;
          approved = who.aprovado;
          destination = approved ? _Destination.central : _Destination.account;
          timer?.cancel();
          timer = Timer(remaining, expire);
          return;
        }
      } on DriverFailure catch (error) {
        if (active(version) && error.status == 401) await forget();
        rethrow;
      }
    }
    await forget();
    throw const DriverFailure('Sessão expirada. Entre novamente.');
  }

  void expire() {
    if (mounted && grant != null) {
      generation++;
      run(() async {
        await forget();
        notice = 'Sessão expirada. Entre novamente.';
      });
    }
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed &&
        grant != null &&
        !grant!.expires.isAfter(DateTime.now())) {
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
        if (error.status != 401) notice = 'Você saiu deste aparelho. A revogação no servidor não pôde ser confirmada.';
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
            approved = false;
          });
          if (saved != null) run(() => identify(saved));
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
              canPop: !busy && !approved,
              onPopInvokedWithResult: (popped, _) {
                if (!popped && approved && !busy) {
                  setState(() => destination = _Destination.central);
                }
              },
              child: AccountPage(
                name: name!,
                phoneVerified: phoneVerified,
                emailVerified: verified,
                busy: busy,
                notice: notice,
                back: () {
                  if (approved) {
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
                    final current = await widget.api.perfil(saved.token);
                    if (mounted && grant == saved) {
                      setState(() {
                        verified = current.emailVerificado;
                        phoneVerified = current.celularVerificado;
                      });
                    }
                  },
                ),
              ),
            ),
    );
  }
}
