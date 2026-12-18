import '../../shared/document_preview.dart';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/driver_api.dart';
import '../../core/theme.dart';
import '../../shared/driver_mark.dart';
import '../../core/driver_date.dart';
import '../../shared/driver_date_picker.dart';
import '../../core/document_picker.dart';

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
  Uint8List? bytes, existingBytes;
  bool busy = false, ear = false, loadingExisting = false;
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
    existingBytes = null;
    loadingExisting = false;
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

  Future<void> loadExisting(String type) async {
    final token = widget.token;
    setState(() {
      existingBytes = null;
      loadingExisting = true;
    });
    try {
      final downloaded = await widget.api.downloadPersonalDocument(token, type);
      if (!mounted || widget.token != token || editing != type) return;
      setState(() {
        existingBytes = downloaded;
        loadingExisting = false;
      });
    } on DriverFailure catch (e) {
      if (!mounted || widget.token != token || editing != type) return;
      if (e.status == 401) {
        widget.expired();
      } else {
        setState(() => loadingExisting = false);
      }
    } catch (_) {
      if (mounted && widget.token == token && editing == type) {
        setState(() => loadingExisting = false);
      }
    }
  }

  Future<void> load() => run(() async {
    status = await widget.api.personalStatus(widget.token);
  });

  Future<void> select() => run(() async {
    final photo = editing == 'FOTO_PERFIL';
    final jpegOnly = photo || editing == 'TOXICOLOGICO';
    try {
      final file = await pickDocument(camera: photo, jpegOnly: jpegOnly);
      if (file == null || !mounted) return;
      bytes = file.bytes;
      filename = file.name;
    } on DriverFailure {
      bytes = null;
      filename = null;
      rethrow;
    }
  });
  Future<void> submit() => run(() async {
    final type = editing!;
    try {
      await widget.api.uploadPersonal(
        widget.token,
        type,
        bytes!,
        ear: type == 'CNH' ? ear : null,
        validity: validity == null ? null : DriverDate.iso(validity!),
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
  Widget build(BuildContext context) => Theme(
    data: driverAppearance(context),
    child: Builder(builder: page),
  );

  Widget page(BuildContext context) {
    final analysis = status?['analise'];
    final photo = editing == 'FOTO_PERFIL';
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) back();
      },
      child: Scaffold(
        body: SafeArea(
          child: ListView(
            padding: const EdgeInsets.all(16),
            children: [
              DriverPageHeader(
                title: 'Meus documentos',
                back: busy ? null : back,
              ),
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
                  Card(
                    child: Padding(
                      padding: const EdgeInsets.symmetric(vertical: 12),
                      child: ListTile(
                        leading: const CircleAvatar(
                          child: Icon(Icons.description_outlined),
                        ),
                        title: Text(switch (analysis['situacao']) {
                          'PENDENTE' => 'Cadastro pendente',
                          'REJEITADO' => 'Cadastro rejeitado',
                          'APROVADO' => 'Cadastro aprovado',
                          _ => 'Situação indisponível',
                        }, style: Theme.of(context).textTheme.titleLarge),
                        subtitle: const Text(
                          'Acompanhe a situação dos seus documentos.',
                        ),
                      ),
                    ),
                  ),
                  const SizedBox(height: 16),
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
                      Padding(
                        padding: const EdgeInsets.only(bottom: 8),
                        child: Card(
                          child: ListTile(
                            leading: Icon(switch (item['tipo']) {
                              'CNH' => Icons.badge_outlined,
                              'FOTO_PERFIL' => Icons.person_outline,
                              'RESIDENCIA' => Icons.home_outlined,
                              'ANTECEDENTES' => Icons.shield_outlined,
                              _ => Icons.science_outlined,
                            }),
                            title: Text(labels[item['tipo']]!),
                            subtitle: Text(
                              [
                                item['obrigatorio'] == true
                                    ? 'Obrigatório'
                                    : 'Facultativo',
                                item['revisaoAtual'] == null
                                    ? 'Ausente'
                                    : 'Enviado',
                                if (item['tipo'] == 'CNH' &&
                                    item['ear'] == true)
                                  'EAR',
                                if (item['validade'] is String)
                                  'Validade: ${item['validade']}',
                              ].join(' · '),
                            ),
                            trailing: Row(
                              mainAxisSize: MainAxisSize.min,
                              children: [
                                DecoratedBox(
                                  decoration: BoxDecoration(
                                    color: item['revisaoAtual'] == null
                                        ? Colors.amber.shade900
                                        : Colors.green.shade800,
                                    borderRadius: BorderRadius.circular(20),
                                  ),
                                  child: Padding(
                                    padding: const EdgeInsets.symmetric(
                                      horizontal: 7,
                                      vertical: 3,
                                    ),
                                    child: Text(
                                      item['revisaoAtual'] == null
                                          ? 'Ausente'
                                          : 'Enviado',
                                      style: const TextStyle(
                                        color: Colors.white,
                                        fontWeight: FontWeight.bold,
                                        fontSize: 12,
                                      ),
                                    ),
                                  ),
                                ),
                                const Icon(Icons.chevron_right),
                              ],
                            ),
                            onTap: busy
                                ? null
                                : () {
                                    final tipo = item['tipo'] as String;
                                    final rawValidade = item['validade'];
                                    setState(() {
                                      editing = tipo;
                                      message = null;
                                      bytes = null;
                                      filename = null;
                                      existingBytes = null;
                                      ear = item['ear'] == true;
                                      validity = rawValidade is String
                                          ? DateTime.tryParse(rawValidade)
                                          : null;
                                    });
                                    if (item['revisaoAtual'] != null) {
                                      loadExisting(tipo);
                                    }
                                  },
                          ),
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
                if (bytes != null)
                  DocumentPreview(bytes: bytes!, initiallyOpen: photo)
                else if (loadingExisting)
                  const Padding(
                    padding: EdgeInsets.symmetric(vertical: 8),
                    child: LinearProgressIndicator(),
                  )
                else if (existingBytes != null) ...[
                  Text(
                    photo
                        ? 'Foto de perfil atual cadastrada:'
                        : 'Documento atual cadastrado:',
                  ),
                  DocumentPreview(bytes: existingBytes!, initiallyOpen: photo),
                ],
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
                            final date = await pickDriverDate(
                              context,
                              validity,
                            );
                            if (date != null && mounted) {
                              setState(() => validity = date);
                            }
                          },
                    child: Text(
                      validity != null
                          ? DriverDate.display(validity!)
                          : (editing == 'CNH'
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
