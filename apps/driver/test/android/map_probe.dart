import 'package:fairgo_driver/features/central/driver_map.dart';
import 'package:material_ui/material_ui.dart';

// Test-only APK entry point; exercises the actual Flutter engine and native view.
void main() => runApp(const MaterialApp(home: MapProbe()));

class MapProbe extends StatefulWidget {
  const MapProbe({super.key});
  @override
  State<MapProbe> createState() => _MapProbeState();
}

class _MapProbeState extends State<MapProbe> {
  bool visible = true;
  String camera = 'pending';
  @override
  Widget build(BuildContext context) => PopScope(
    canPop: false,
    onPopInvokedWithResult: (popped, _) {
      if (!popped) {
        setState(() {
          visible = !visible;
          camera = 'pending';
        });
      }
    },
    child: Scaffold(
      body: SafeArea(
        child: visible
            ? Column(
                children: [
                  Text('camera=$camera'),
                  Expanded(
                    child: DriverMap(
                      onCamera: (value) {
                        if (mounted) setState(() => camera = value);
                      },
                    ),
                  ),
                ],
              )
            : const Text('Mapa desmontado'),
      ),
    ),
  );
}
