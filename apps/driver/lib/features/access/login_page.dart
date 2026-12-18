import 'package:material_ui/material_ui.dart';

import '../../shared/driver_mark.dart';
import '../../shared/sensitive_field.dart';

class LoginPage extends StatefulWidget {
  const LoginPage({
    super.key,
    required this.busy,
    required this.notice,
    required this.login,
    required this.recover,
  });
  final bool busy;
  final String? notice;
  final Future<void> Function(String, String, VoidCallback) login;
  final Future<void> Function() recover;
  @override
  State<LoginPage> createState() => _LoginPageState();
}

class _LoginPageState extends State<LoginPage> {
  final id = TextEditingController();
  final password = TextEditingController();
  bool get busy => widget.busy;
  String? get notice => widget.notice;
  void submit() {
    widget.login(id.text.trim(), password.text, () {
      if (mounted) password.clear();
    });
  }

  @override
  void dispose() {
    id.dispose();
    password.dispose();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) {
    final dark = Theme.of(context).brightness == Brightness.dark;
    final label = Theme.of(context).textTheme.titleMedium
        ?.copyWith(fontWeight: FontWeight.bold);
    return PopScope(
      canPop: !busy,
      child: Scaffold(
        body: SafeArea(
          child: ListView(
            padding: EdgeInsets.fromLTRB(20, dark ? 28 : 36, 20, 24),
            children: [
              const LoginBrand(),
              SizedBox(height: dark ? 16 : 28),
              Text(
                'Entrar',
                style: Theme.of(context).textTheme.headlineLarge
                    ?.copyWith(fontWeight: FontWeight.w800),
              ),
              const SizedBox(height: 20),
              Text('Número de cadastro ou e-mail', style: label),
              const SizedBox(height: 8),
              TextField(
                controller: id,
                enabled: !busy,
                autocorrect: false,
                enableSuggestions: false,
                decoration: const InputDecoration(
                  hintText: 'Cadastro ou e-mail',
                  hintMaxLines: 2,
                ),
              ),
              const SizedBox(height: 20),
              Text('Senha', style: label),
              const SizedBox(height: 8),
              SensitiveField(
                hint: 'Digite sua senha',
                label: 'Senha',
                controller: password,
                enabled: !busy,
                onSubmitted: (_) => submit(),
              ),
              const SizedBox(height: 24),
              FilledButton(
                onPressed: busy ? null : submit,
                child: const Text('Entrar'),
              ),
              TextButton(
                onPressed: busy
                    ? null
                    : () async {
                        password.clear();
                        await widget.recover();
                      },
                child: const Text('Esqueci minha senha'),
              ),
              if (busy) const LinearProgressIndicator(),
              if (notice != null)
                Semantics(liveRegion: true, child: Text(notice!)),
            ],
          ),
        ),
      ),
    );
  }
}
