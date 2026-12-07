import 'dart:async';
import 'dart:ui' as ui;

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

/// Renders the selected bytes without reopening the picker or caching an image.
class DocumentPreview extends StatefulWidget {
  DocumentPreview({required this.bytes, this.initiallyOpen = false})
    : super(key: ObjectKey(bytes));
  final Uint8List bytes;
  final bool initiallyOpen;

  @override
  State<DocumentPreview> createState() => _DocumentPreviewState();
}

class _DocumentPreviewState extends State<DocumentPreview> {
  static const channel = MethodChannel('br.fairgo.driver/preview');
  static int sequence = 0;
  int? request;
  int page = 0, pages = 0;
  bool open = false, failed = false;
  ui.Image? image;

  @override
  void initState() {
    super.initState();
    if (widget.initiallyOpen) unawaited(render(0));
  }

  Future<void> render(int index) async {
    final id = ++sequence;
    setState(() {
      request = id;
      open = true;
      failed = false;
      image?.dispose();
      image = null;
    });
    try {
      final result = await channel.invokeMapMethod<String, dynamic>('render', {
        'id': id,
        'bytes': widget.bytes,
        'page': index,
      });
      if (!mounted || request != id) return;
      final count = result?['pages'];
      final raster = result?['image'];
      if (count is! int || count <= index || raster is! Uint8List) {
        throw const FormatException();
      }
      final codec = await ui.instantiateImageCodec(raster);
      try {
        final frame = await codec.getNextFrame();
        if (!mounted || request != id) {
          frame.image.dispose();
          return;
        }
        setState(() {
          image = frame.image;
          page = index;
          pages = count;
          request = null;
        });
      } finally {
        codec.dispose();
      }
    } catch (_) {
      if (mounted && request == id) {
        setState(() {
          failed = true;
          request = null;
        });
      }
    }
  }

  void release() {
    final id = request;
    request = null;
    if (id != null) {
      unawaited(
        channel
            .invokeMethod<void>('cancel', {'id': id})
            .catchError((Object _) {}),
      );
    }
    image?.dispose();
    image = null;
  }

  @override
  void dispose() {
    release();
    super.dispose();
  }

  @override
  Widget build(BuildContext context) => Column(
    children: [
      TextButton.icon(
        icon: const Icon(Icons.visibility_outlined),
        label: Text(open ? 'Fechar prévia' : 'Visualizar documento'),
        onPressed: () {
          if (open) {
            release();
            setState(() {
              open = false;
              page = 0;
              pages = 0;
            });
          } else {
            render(0);
          }
        },
      ),
      if (open) ...[
        if (request != null)
          const LinearProgressIndicator(semanticsLabel: 'Preparando prévia'),
        if (failed)
          const Text(
            'Prévia indisponível. Confira se o arquivo está legível e sem senha.',
          ),
        if (image != null)
          SizedBox(
            width: double.infinity,
            height: 240,
            child: InteractiveViewer(
              key: ValueKey(page),
              maxScale: 5,
              child: RawImage(image: image, fit: BoxFit.contain),
            ),
          ),
        if (pages > 1)
          Row(
            mainAxisAlignment: MainAxisAlignment.center,
            children: [
              IconButton(
                tooltip: 'Página anterior',
                icon: const Icon(Icons.chevron_left),
                onPressed: request == null && page > 0
                    ? () => render(page - 1)
                    : null,
              ),
              Flexible(child: Text('Página ${page + 1} de $pages')),
              IconButton(
                tooltip: 'Próxima página',
                icon: const Icon(Icons.chevron_right),
                onPressed: request == null && page + 1 < pages
                    ? () => render(page + 1)
                    : null,
              ),
            ],
          ),
      ],
    ],
  );
}
