import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/driver_api.dart';

const labels = {
  'CNH': 'CNH definitiva com EAR',
  'FOTO_PERFIL': 'Foto de perfil',
  'RESIDENCIA': 'Comprovante de residência',
  'ANTECEDENTES': 'Antecedentes criminais',
  'TOXICOLOGICO': 'Exame toxicológico',
};

class DocumentsPage extends StatefulWidget {
  const DocumentsPage({
    super.key,
    required this.api,
    required this.token,
    required this.back,
    required this.expired,
  });
  final DriverApi api;
  final String token;
  final VoidCallback back, expired;
  @override
  State<DocumentsPage> createState() => _DocumentsPageState();
}

class _DocumentsPageState extends State<DocumentsPage> {
  Map<String, dynamic>? status;
  String? editing, message, filename;
  Uint8List? bytes;
  bool busy = false, ear = false;
  DateTime? validity;

  @override
  void initState() {
    super.initState();
    load();
  }

  void clear() {
    editing = null;
    filename = null;
    bytes = null;
    validity = null;
    ear = false;
  }

  Future<void> run(Future<void> Function() action) async {
    if (busy) return;
    setState(() {
      busy = true;
      message = null;
    });
    try {
      await action();
    } on DriverFailure catch (e) {
      if (mounted) {
        if (e.status == 401) {
          widget.expired();
        } else {
          message = e.message;
        }
      }
    } on PlatformException catch (e) {
      message = e.code == 'size'
          ? 'O limite é 4 MiB.'
          : 'Não foi possível obter o arquivo.';
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  Future<void> load() => run(() async {
    status = await widget.api.personalStatus(widget.token);
  });

  Future<void> select() => run(() async {
    final photo = editing == 'FOTO_PERFIL';
    final jpegOnly = photo || editing == 'TOXICOLOGICO';
    final result = await const MethodChannel(
      'br.fairgo.driver/pdf',
    ).invokeMapMethod<String, dynamic>(photo ? 'camera' : 'personal', jpegOnly);
    if (result == null || !mounted) return;
    final data = result['bytes'] as Uint8List;
    final jpeg =
        data.length >= 3 && data[0] == 255 && data[1] == 216 && data[2] == 255;
    final pdf =
        data.length >= 5 && String.fromCharCodes(data.take(5)) == '%PDF-';
    if (data.length > 4194304 || !(jpeg || (pdf && !jpegOnly))) {
      bytes = null;
      filename = null;
      throw const DriverFailure('Confira o formato e o limite de 4 MiB.');
    }
    bytes = data;
    filename = result['nome'] as String?;
  });
  Future<void> submit() => run(() async {
    final type = editing!;
    try {
      await widget.api.uploadPersonal(
        widget.token,
        type,
        bytes!,
        ear: type == 'CNH' ? ear : null,
        validity: validity?.toIso8601String().substring(0, 10),
      );
    } on DriverFailure catch (e) {
      if (e.status == 401) rethrow;
      clear();
      status = null;
      status = await widget.api.personalStatus(widget.token);
      message =
          'Envio sem confirmação. Confira a situação antes de tentar novamente. ${e.message}';
      return;
    }
    clear();
    status = null;
    status = await widget.api.personalStatus(widget.token);
    message = 'Documento enviado para análise.';
  });

  void back() {
    if (busy) return;
    if (editing == null) {
      widget.back();
    } else {
      setState(() {
        clear();
        message = null;
      });
    }
  }

  @override
  Widget build(BuildContext context) {
    final analysis = status?['analise'];
    final photo = editing == 'FOTO_PERFIL';
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) back();
      },
      child: Scaffold(
        appBar: AppBar(
          title: const Text('Meus documentos'),
          leading: IconButton(
            tooltip: 'Voltar',
            onPressed: busy ? null : back,
            icon: const Icon(Icons.arrow_back),
          ),
        ),
        body: SafeArea(
          child: ListView(
            padding: const EdgeInsets.all(16),
            children: [
              if (busy) const LinearProgressIndicator(),
              if (message != null)
                Semantics(liveRegion: true, child: Text(message!)),
              if (editing == null) ...[
                if (status == null && !busy)
                  TextButton(
                    onPressed: load,
                    child: const Text('Consultar novamente'),
                  ),
                if (status != null) ...[
                  Text('Situação cadastral: ${analysis['situacao']}'),
                  if (analysis['orientacaoPublica'] != null)
                    Text(
                      [
                        if (labels[analysis['documentoAfetado']] != null)
                          labels[analysis['documentoAfetado']],
                        analysis['orientacaoPublica'],
                      ].join(' — '),
                    ),
                  for (final item in status!['documentos'])
                    if (labels.containsKey(item['tipo']))
                      Card(
                        color: const Color(0xff272c31),
                        child: ListTile(
                          leading: Icon(
                            item['revisaoAtual'] == null
                                ? Icons.description_outlined
                                : Icons.task_alt,
                            color: item['revisaoAtual'] == null
                                ? Theme.of(context).colorScheme.outline
                                : Theme.of(context).colorScheme.primary,
                          ),
                          title: Text(labels[item['tipo']]!),
                          subtitle: Text(
                            '${item['obrigatorio'] == true ? 'Obrigatório' : 'Facultativo'} · ${item['revisaoAtual'] == null ? 'Ausente' : 'Enviado'}',
                          ),
                          trailing: const Icon(Icons.chevron_right),
                          onTap: busy
                              ? null
                              : () => setState(() {
                                  editing = item['tipo'];
                                  message = null;
                                }),
                        ),
                      ),
                ],
              ] else ...[
                Text(
                  labels[editing]!,
                  style: Theme.of(context).textTheme.titleLarge,
                ),
                Text(
                  photo
                      ? 'Tire uma foto frontal e nítida, sem óculos escuros.'
                      : editing == 'RESIDENCIA'
                      ? 'Selecione um comprovante em seu nome.'
                      : editing == 'CNH'
                      ? 'A CNH deve ser definitiva e válida.'
                      : 'Selecione o documento para conferência.',
                ),
                Text(
                  '${photo || editing == 'TOXICOLOGICO' ? 'JPEG' : 'JPEG ou PDF'} · até 4 MiB',
                ),
                if (photo && bytes != null)
                  Image.memory(
                    bytes!,
                    height: 180,
                    cacheWidth: 400,
                    errorBuilder: (_, _, _) =>
                        const Text('Prévia indisponível'),
                  ),
                if (filename != null) Text(filename!),
                OutlinedButton(
                  onPressed: busy ? null : select,
                  child: Text(
                    photo
                        ? (bytes == null ? 'Abrir câmera' : 'Tirar outra foto')
                        : (bytes == null
                              ? 'Selecionar arquivo'
                              : 'Trocar arquivo'),
                  ),
                ),
                if (editing == 'CNH')
                  CheckboxListTile(
                    title: const Text('Minha CNH possui EAR'),
                    value: ear,
                    onChanged: busy
                        ? null
                        : (v) => setState(() => ear = v == true),
                  ),
                if (!photo)
                  TextButton(
                    onPressed: busy
                        ? null
                        : () async {
                            final date = await showDatePicker(
                              context: context,
                              initialDate: validity ?? DateTime.now(),
                              firstDate: DateTime(1900),
                              lastDate: DateTime(2200),
                            );
                            if (date != null && mounted) {
                              setState(() => validity = date);
                            }
                          },
                    child: Text(
                      validity?.toIso8601String().substring(0, 10) ??
                          (editing == 'CNH'
                              ? 'Informar validade da CNH'
                              : 'Informar validade, se aplicável'),
                    ),
                  ),
                FilledButton(
                  onPressed:
                      busy ||
                          bytes == null ||
                          (editing == 'CNH' &&
                              (!ear ||
                                  validity == null ||
                                  validity!.isBefore(
                                    DateUtils.dateOnly(DateTime.now()),
                                  )))
                      ? null
                      : submit,
                  child: const Text('Confirmar envio'),
                ),
                TextButton(
                  onPressed: busy ? null : back,
                  child: const Text('Cancelar'),
                ),
              ],
            ],
          ),
        ),
      ),
    );
  }
}
