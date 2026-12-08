import 'package:material_ui/material_ui.dart';

import '../../core/theme.dart';
import '../../shared/driver_mark.dart';

class AccountPage extends StatelessWidget {
  const AccountPage({
    super.key,
    required this.name,
    required this.phoneVerified,
    required this.emailVerified,
    required this.busy,
    this.notice,
    this.retryProfile,
    required this.back,
    required this.documents,
    required this.vehicles,
    required this.logout,
    required this.verification,
  });
  final String name;
  final String? notice;
  final VoidCallback? retryProfile;
  final bool phoneVerified, emailVerified, busy;
  final VoidCallback back, documents, vehicles, logout;
  final Widget verification;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final dark = theme.brightness == Brightness.dark;
    Widget surface(Widget child) => Card(child: child);
    Widget destination(String label, IconData icon, VoidCallback open) =>
        surface(
          ListTile(
            enabled: !busy,
            leading: Icon(icon),
            title: Text(
              label,
              style: const TextStyle(fontWeight: FontWeight.bold),
            ),
            trailing: const Icon(Icons.chevron_right),
            onTap: open,
          ),
        );
    Widget status(String label, bool checked) => Row(
      children: [
        Icon(
          checked ? Icons.check_circle : Icons.schedule,
          size: 20,
          color: checked
              ? (dark ? Colors.greenAccent : Colors.green.shade800)
              : theme.colorScheme.onSurfaceVariant,
        ),
        const SizedBox(width: 8),
        Expanded(
          child: Text(
            checked ? '$label verificado' : '$label pendente de verificação',
          ),
        ),
      ],
    );
    return Scaffold(
      body: SafeArea(
        child: Center(
          child: ConstrainedBox(
            constraints: const BoxConstraints(maxWidth: contentWidth),
            child: ListView(
              padding: const EdgeInsets.fromLTRB(16, 20, 16, 24),
              children: [
                DriverPageHeader(
                  title: 'Minha conta',
                  back: busy ? null : back,
                ),
                surface(
                  Padding(
                    padding: const EdgeInsets.all(16),
                    child: Row(
                      children: [
                        Container(
                          width: 60,
                          height: 60,
                          decoration: BoxDecoration(
                            shape: BoxShape.circle,
                            border: Border.all(color: electricBlue, width: 2),
                          ),
                          child: const Icon(
                            Icons.person_outline,
                            size: 36,
                            color: electricBlue,
                          ),
                        ),
                        const SizedBox(width: 12),
                        Expanded(
                          child: Container(
                            padding: const EdgeInsets.only(left: 12),
                            decoration: BoxDecoration(
                              border: Border(
                                left: BorderSide(color: theme.dividerColor),
                              ),
                            ),
                            child: Column(
                              crossAxisAlignment: CrossAxisAlignment.start,
                              children: [
                                Text(
                                  name,
                                  style: theme.textTheme.titleLarge?.copyWith(
                                    fontWeight: FontWeight.bold,
                                  ),
                                ),
                                const SizedBox(height: 8),
                                status('Celular', phoneVerified),
                                const SizedBox(height: 4),
                                status('E-mail', emailVerified),
                              ],
                            ),
                          ),
                        ),
                      ],
                    ),
                  ),
                ),
                if (!emailVerified) verification,
                const SizedBox(height: 16),
                destination(
                  'Meus documentos',
                  Icons.description_outlined,
                  documents,
                ),
                const SizedBox(height: 16),
                destination(
                  'Meus veículos',
                  Icons.directions_car_outlined,
                  vehicles,
                ),
                const SizedBox(height: 24),
                FilledButton.icon(
                  onPressed: busy ? null : logout,
                  icon: const Icon(Icons.logout),
                  label: const Text('Sair'),
                ),
                if (retryProfile != null)
                  TextButton(
                    onPressed: busy ? null : retryProfile,
                    child: const Text('Atualizar perfil'),
                  ),
                if (busy) const LinearProgressIndicator(),
                if (notice != null)
                  Semantics(liveRegion: true, child: Text(notice!)),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
