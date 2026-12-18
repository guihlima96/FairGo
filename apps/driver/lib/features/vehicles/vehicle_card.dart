import 'package:material_ui/material_ui.dart';

import 'vehicle.dart';

class VehicleCard extends StatelessWidget {
  const VehicleCard({super.key, required this.vehicle, required this.onTap});

  final Vehicle vehicle;
  final VoidCallback? onTap;

  @override
  Widget build(BuildContext context) {
    final theme = Theme.of(context);
    final data = vehicle.data;
    return Card(
      child: Semantics(
        button: true,
        enabled: onTap != null,
        child: InkWell(
          onTap: onTap,
          child: Padding(
            padding: const EdgeInsets.all(16),
            child: Column(
              crossAxisAlignment: CrossAxisAlignment.start,
              children: [
                Row(
                  children: [
                    Icon(
                      Icons.directions_car_outlined,
                      color: theme.colorScheme.primary,
                    ),
                    const SizedBox(width: 12),
                    Expanded(
                      child: Text(
                        vehicle.plate,
                        style: theme.textTheme.titleLarge,
                      ),
                    ),
                    const Icon(Icons.chevron_right),
                  ],
                ),
                const SizedBox(height: 12),
                Text(
                  'Situação cadastral: ${vehicle.status}',
                  style: theme.textTheme.labelLarge,
                ),
                const SizedBox(height: 8),
                Text(
                  data == null
                      ? 'Cadastro incompleto: informe os dados técnicos.'
                      : '${data.year} · ${data.doors} portas · ${data.air ? "Com" : "Sem"} ar-condicionado',
                ),
                if (data != null)
                  Text(
                    'Município: ${VehicleData.municipalityLabel(data.city)}',
                  ),
                Text(
                  vehicle.crlv == null
                      ? 'CRLV ainda não anexado'
                      : 'CRLV anexado',
                ),
              ],
            ),
          ),
        ),
      ),
    );
  }
}
