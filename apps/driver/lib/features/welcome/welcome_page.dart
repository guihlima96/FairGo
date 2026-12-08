import 'package:material_ui/material_ui.dart';

import '../../core/routes.dart';
import '../../core/theme.dart';
import '../../shared/driver_mark.dart';

class WelcomePage extends StatelessWidget {
  const WelcomePage({super.key});

  @override
  Widget build(BuildContext context) => Theme(
    data: driverAppearance(context),
    child: Builder(builder: page),
  );

  Widget page(BuildContext context) {
    final theme = Theme.of(context);
    return Scaffold(
      body: SafeArea(
        child: LayoutBuilder(
          builder: (context, constraints) => SingleChildScrollView(
            child: ConstrainedBox(
              constraints: BoxConstraints(minHeight: constraints.maxHeight),
              child: Center(
                child: ConstrainedBox(
                  constraints: const BoxConstraints(maxWidth: 448),
                  child: Padding(
                    padding: const EdgeInsets.symmetric(
                      horizontal: 20,
                      vertical: 32,
                    ),
                    child: Column(
                      mainAxisSize: MainAxisSize.min,
                      crossAxisAlignment: CrossAxisAlignment.stretch,
                      children: [
                        const LoginBrand.vertical(),
                        Text(
                          'App do motorista',
                          textAlign: TextAlign.center,
                          style: theme.textTheme.titleLarge,
                        ),
                        const SizedBox(height: 52),
                        Semantics(
                          header: true,
                          child: Text(
                            'Boas-vindas',
                            textAlign: TextAlign.center,
                            style: theme.textTheme.displaySmall?.copyWith(
                              fontWeight: FontWeight.bold,
                            ),
                          ),
                        ),
                        const SizedBox(height: 56),
                        FilledButton(
                          onPressed: () =>
                              Navigator.pushNamed(context, DriverRoutes.login),
                          child: const Text('Entrar'),
                        ),
                        const SizedBox(height: 12),
                        OutlinedButton(
                          style: theme.filledButtonTheme.style?.copyWith(
                            backgroundColor: const WidgetStatePropertyAll(
                              Colors.transparent,
                            ),
                            foregroundColor: WidgetStatePropertyAll(
                              theme.colorScheme.onSurface,
                            ),
                            side: WidgetStatePropertyAll(
                              BorderSide(
                                color: theme.brightness == Brightness.dark
                                    ? outline
                                    : theme.colorScheme.onSurface,
                                width: 1.5,
                              ),
                            ),
                          ),
                          onPressed: () =>
                              Navigator.pushNamed(context, DriverRoutes.signup),
                          child: const Text('Criar conta'),
                        ),
                      ],
                    ),
                  ),
                ),
              ),
            ),
          ),
        ),
      ),
    );
  }
}
