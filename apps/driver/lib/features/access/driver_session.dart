import 'dart:async';

import 'package:material_ui/material_ui.dart';

import '../../core/driver_api.dart';
import '../../core/session_store.dart';
import '../../core/theme.dart';
import 'login_page.dart';
import 'session_api.dart';
import 'session_controller.dart';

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
  const DriverSession({
    super.key,
    required this.api,
    required this.store,
    this.clock = DateTime.now,
  });
  final DriverApi api;
  final SessionStore store;
  final DateTime Function() clock;
  @override
  State<DriverSession> createState() => _DriverSessionState();
}

class _DriverSessionState extends State<DriverSession>
    with WidgetsBindingObserver {
  late final SessionController controller;
  _Destination destination = _Destination.account;

  @override
  void initState() {
    super.initState();
    WidgetsBinding.instance.addObserver(this);
    controller = SessionController(
      api: widget.api,
      store: widget.store,
      clock: widget.clock,
      onProfileLoaded: (initial, changed) {
        if (initial || changed) {
          destination = controller.canAccessCentral
              ? _Destination.central
              : _Destination.account;
        }
      },
      onSessionCleared: () {
        destination = _Destination.account;
      },
    )..addListener(_onChanged);
    unawaited(controller.run(controller.restore));
  }

  void _onChanged() {
    if (mounted) setState(() {});
  }

  @override
  void didChangeAppLifecycleState(AppLifecycleState state) {
    if (state == AppLifecycleState.resumed) {
      controller.onAppResumed();
    }
  }

  @override
  void dispose() {
    WidgetsBinding.instance.removeObserver(this);
    controller.removeListener(_onChanged);
    controller.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final currentGrant = controller.grant;
    final version = controller.generation;
    final scoped = SessionApi(controller, version);
    Future<void> unauthorized() async {
      if (currentGrant == null || !mounted) return;
      await controller.handleUnauthorized(currentGrant.token, version);
    }

    if (destination == _Destination.documents && currentGrant != null) {
      return DocumentsPage(
        api: scoped,
        token: currentGrant.token,
        expired: unauthorized,
        back: () {
          if (!controller.active(version)) return;
          final saved = controller.grant;
          setState(() {
            destination = _Destination.account;
            controller.needsRefresh = true;
          });
          if (saved != null) {
            unawaited(controller.run(() => controller.updateProfile(saved)));
          }
        },
      );
    }
    if ((destination == _Destination.vehiclesFromAccount ||
            destination == _Destination.vehiclesFromCentral) &&
        currentGrant != null) {
      return VehiclesPage(
        api: scoped,
        token: currentGrant.token,
        back: () => setState(
          () => destination = destination == _Destination.vehiclesFromCentral
              ? _Destination.central
              : _Destination.account,
        ),
        expired: unauthorized,
      );
    }
    if (currentGrant != null &&
        controller.canAccessCentral &&
        destination == _Destination.central) {
      return Theme(
        data: driverAppearance(context),
        child: DriverCentral(
          profile: () => setState(() => destination = _Destination.account),
          vehicles: () =>
              setState(() => destination = _Destination.vehiclesFromCentral),
          logout: controller.logout,
          regularizing: !controller.approved,
        ),
      );
    }
    return Theme(
      data: driverAppearance(context),
      child: controller.name == null
          ? LoginPage(
              busy: controller.busy,
              notice: controller.notice,
              login: controller.login,
              recover: () async {
                final reset = await Navigator.push<bool>(
                  context,
                  MaterialPageRoute(
                    builder: (_) => RecoveryPage(api: widget.api),
                  ),
                );
                if (reset == true && controller.active(version)) {
                  await controller.run(() async {
                    final saved = await widget.store.read();
                    if (!controller.active(version)) return;
                    if (saved != null) {
                      try {
                        await widget.api.perfil(saved.token);
                      } on DriverFailure {
                        if (!controller.active(version)) return;
                        await controller.forget(
                          message: 'Senha redefinida. Entre com a nova senha.',
                        );
                        return;
                      }
                    }
                    if (!controller.active(version)) return;
                    controller.notice =
                        'Senha redefinida. Entre com a nova senha.';
                  });
                }
              },
            )
          : PopScope(
              canPop:
                  !controller.busy &&
                  !controller.canAccessCentral &&
                  !controller.needsRefresh,
              onPopInvokedWithResult: (popped, _) {
                if (!popped && controller.needsRefresh && !controller.busy) {
                  unawaited(
                    controller.run(
                      () => controller.updateProfile(currentGrant),
                    ),
                  );
                } else if (!popped &&
                    controller.canAccessCentral &&
                    !controller.busy) {
                  setState(() => destination = _Destination.central);
                }
              },
              child: AccountPage(
                name: controller.name!,
                retryProfile: controller.needsRefresh
                    ? () => unawaited(
                        controller.run(
                          () => controller.updateProfile(currentGrant!),
                        ),
                      )
                    : null,
                phoneVerified: controller.phoneVerified,
                emailVerified: controller.verified,
                busy: controller.busy,
                notice: controller.notice,
                back: () {
                  if (controller.needsRefresh) {
                    unawaited(
                      controller.run(
                        () => controller.updateProfile(currentGrant),
                      ),
                    );
                  } else if (controller.canAccessCentral) {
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
                logout: controller.logout,
                verification: VerificationPanel(
                  api: scoped,
                  token: currentGrant!.token,
                  showStatus: false,
                  expired: unauthorized,
                  refresh: () async {
                    if (!controller.active(version)) return;
                    final saved = controller.grant;
                    if (saved == null) return;
                    await controller.updateProfile(saved);
                  },
                ),
              ),
            ),
    );
  }
}
