import 'package:material_ui/material_ui.dart';

import '../../shared/driver_mark.dart';
import 'location_panel.dart';

class DriverCentral extends StatelessWidget {
  const DriverCentral({
    super.key,
    required this.profile,
    required this.vehicles,
    required this.logout,
  });
  final VoidCallback profile, vehicles, logout;
  @override
  Widget build(BuildContext context) => Scaffold(
    backgroundColor: const Color(0xff202326),
    appBar: AppBar(
      leading: const Padding(padding: EdgeInsets.all(10), child: DriverMark()),
      title: const Text('FairGo Driver'),
      actions: [
        IconButton(
          tooltip: 'Perfil',
          icon: const Icon(Icons.person_outline),
          onPressed: profile,
        ),
        IconButton(
          tooltip: 'Meus veículos',
          icon: const Icon(Icons.directions_car_outlined),
          onPressed: vehicles,
        ),
        IconButton(
          tooltip: 'Sair',
          icon: const Icon(Icons.logout),
          onPressed: logout,
        ),
      ],
    ),
    body: SafeArea(
      child: Stack(
        children: [
          const Positioned.fill(
            top: 62,
            child: Center(
              child: SingleChildScrollView(
                child: Column(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(
                      Icons.map_outlined,
                      size: 48,
                      color: Color(0xffb6bdc4),
                    ),
                    SizedBox(height: 12),
                    Text('Mapa operacional indisponível'),
                    LocationPanel(),
                  ],
                ),
              ),
            ),
          ),
          Positioned(
            top: 16,
            left: 16,
            child: DecoratedBox(
              decoration: BoxDecoration(
                color: const Color(0xff34383b),
                borderRadius: BorderRadius.circular(24),
              ),
              child: const Padding(
                padding: EdgeInsets.symmetric(horizontal: 16, vertical: 9),
                child: Row(
                  mainAxisSize: MainAxisSize.min,
                  children: [
                    Icon(Icons.circle, size: 10, color: Color(0xffc4c8cc)),
                    SizedBox(width: 8),
                    Text('Offline'),
                  ],
                ),
              ),
            ),
          ),
        ],
      ),
    ),
  );
}
