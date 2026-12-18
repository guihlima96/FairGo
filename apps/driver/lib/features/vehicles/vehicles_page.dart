import '../../shared/document_preview.dart';
import '../../shared/driver_mark.dart';

import 'package:flutter/services.dart';
import 'package:material_ui/material_ui.dart';

import '../../core/driver_api.dart';
import '../../core/document_picker.dart';
import '../../core/theme.dart';
import 'vehicle_card.dart';
import '../../shared/input_mask.dart';
import 'vehicle.dart';

enum _View { list, create, detail }

class VehiclesPage extends StatefulWidget {
  const VehiclesPage({
    super.key,
    required this.api,
    required this.token,
    required this.back,
    required this.expired,
  });
  final DriverApi api;
  final String token;
  final VoidCallback back;
  final Future<void> Function() expired;
  @override
  State<VehiclesPage> createState() => _VehiclesState();
}

class _VehiclesState extends State<VehiclesPage> {
  final plate = TextEditingController(),
      year = TextEditingController(),
      doors = TextEditingController(),
      city = TextEditingController();
  List<Vehicle>? items;
  Vehicle? selected;
  bool? air;
  String? notice;
  String? _uncertainRemovalId;
  bool busy = false;
  _View view = _View.list;
  @override
  void initState() {
    super.initState();
    for (final c in [year, doors, city]) {
      c.addListener(_onFormChanged);
    }
    run(list);
  }

  void _onFormChanged() {
    if (mounted && view == _View.detail && !busy) {
      setState(() {});
    }
  }

  Future<void> run(Future<void> Function() operation) async {
    if (busy) return;
    final token = widget.token;
    setState(() {
      busy = true;
      notice = null;
    });
    try {
      await operation();
    } on DriverFailure catch (e) {
      if (!mounted || widget.token != token) return;
      if (e.status == 401) {
        await widget.expired();
      } else {
        notice = e.message;
      }
    } catch (_) {
      if (!mounted || widget.token != token) return;
      notice = 'Resposta indisponível. Atualize a consulta.';
    } finally {
      if (mounted) setState(() => busy = false);
    }
  }

  SelectedDocument? manual;
  Uint8List? pdf;
  Uint8List? existingCrlv;
  bool loadingCrlv = false;
  String? filename;
  Map<String, dynamic>? preview;

  void discard() {
    manual = null;
    existingCrlv = null;
    loadingCrlv = false;
    if (view == _View.create && plate.text == preview?['placa']?['texto']) {
      plate.clear();
    }
    if (view == _View.detail &&
        selected?.data == null &&
        year.text == preview?['fabricacao']?['numero']?.toString()) {
      year.clear();
    }
    pdf = null;
    filename = null;
    preview = null;
  }

  Future<void> pick() async {
    final token = widget.token;
    final originView = view;
    final originVehicleId = selected?.id;
    final Map<String, dynamic>? file;
    try {
      file = await const MethodChannel('br.fairgo.driver/pdf')
          .invokeMapMethod<String, dynamic>('select');
    } on PlatformException catch (error) {
      if (!mounted || widget.token != token) return;
      notice = error.code == 'size'
          ? 'O limite é 4 MiB.'
          : 'Falha ao abrir o documento.';
      return;
    }
    if (file == null ||
        !mounted ||
        widget.token != token ||
        view != originView ||
        selected?.id != originVehicleId) {
      return;
    }
    final name = file['nome'] as String;
    final bytes = file['bytes'] as Uint8List;
    discard();
    final result = await widget.api.analyzePdf(token, bytes);
    if (!mounted ||
        widget.token != token ||
        view != originView ||
        selected?.id != originVehicleId) {
      return;
    }
    filename = name;
    pdf = bytes;
    preview = result;
    if (view == _View.detail &&
        selected?.data == null &&
        year.text.isEmpty &&
        result['fabricacao']['numero'] != null) {
      year.text = result['fabricacao']['numero'].toString();
    }
    if (view == _View.create && result['placa']['estado'] == 'IDENTIFICADO') {
      plate.text = result['placa']['texto'] as String;
    }
  }

  bool get hasUnsavedChanges {
    if (view != _View.detail || selected == null) return false;
    final d = selected!.data;
    if (d == null) {
      return year.text.isNotEmpty ||
          doors.text.isNotEmpty ||
          city.text.isNotEmpty ||
          air != null;
    }
    return year.text != d.year.toString() ||
        doors.text != d.doors.toString() ||
        city.text != d.city ||
        air != d.air;
  }

  Future<void> attach() async {
    if (selected?.data == null || hasUnsavedChanges || discrepancy != null) {
      return;
    }
    final v = selected!;
    await sendAndRefresh(
      v,
      () => widget.api.attachPdf(
        widget.token,
        v,
        pdf!,
        preview!['prova'] as String,
      ),
    );
  }

  Future<void> pickManual() async {
    final token = widget.token;
    final originView = view;
    final originVehicleId = selected?.id;
    final file = await pickDocument();
    if (file != null &&
        mounted &&
        widget.token == token &&
        view == originView &&
        selected?.id == originVehicleId) {
      manual = file;
    }
  }

  Future<void> sendAndRefresh(Vehicle v, Future<void> Function() send) async {
    try {
      await send();
    } on DriverFailure catch (e) {
      if (e.status == 401) rethrow;
      if (!mounted) return;
      discard();
      view = _View.list;
      items = null;
      try {
        await detail(v.id);
        notice =
            '${e.message} Confira a revisão antes de selecionar novamente.';
      } on DriverFailure catch (refreshError) {
        if (refreshError.status == 401) rethrow;
        notice =
            '${e.message} Atualize a lista e confira a revisão antes de selecionar novamente.';
      }
      return;
    }
    if (!mounted) return;
    discard();
    view = _View.list;
    items = null;
    await detail(v.id);
    notice = 'Revisão do CRLV atualizada.';
  }

  String? get discrepancy {
    final p = preview;
    if (p == null) return null;
    if (p['documento'] != 'CRLV') {
      return switch (p['documento']) {
        'SEM_TEXTO' => 'PDF sem camada de texto. Use o cadastro manual.',
        'ILEGIVEL' => 'PDF ilegível ou protegido. Selecione outro arquivo.',
        _ => 'CRLV-e não reconhecido. Use o cadastro manual.',
      };
    }
    if (p['placa']['estado'] != 'IDENTIFICADO' ||
        ['INVALIDO', 'AMBIGUO'].contains(p['fabricacao']['estado'])) {
      return 'Dados inconclusivos. Selecione outro PDF ou prossiga manualmente.';
    }
    if (view == _View.detail && selected!.plate != p['placa']['texto']) {
      return 'A placa do documento diverge da placa cadastrada.';
    }
    if (view == _View.detail && hasUnsavedChanges) {
      return 'Há alterações técnicas não salvas. Salve e confira os dados antes de confirmar o anexo.';
    }
    if (view == _View.detail && selected!.data == null) {
      return 'Salve e confira os dados técnicos antes de confirmar o anexo.';
    }
    if (view == _View.detail &&
        p['fabricacao']['numero'] != null &&
        selected!.data!.year != p['fabricacao']['numero']) {
      return 'O ano identificado diverge do cadastro. Confira os dados antes de anexar.';
    }
    return null;
  }

  List<Widget> documentActions() {
    if (!widget.api.crlvAssisted) return const [];
    return [
      TextButton(
        onPressed: busy ? null : () => run(pick),
        child: Text(
          pdf == null ? 'Selecionar CRLV-e (PDF até 4 MiB)' : 'Substituir PDF',
        ),
      ),
      if (filename != null) Text(filename!),
      if (pdf != null) DocumentPreview(bytes: pdf!),
      if (preview != null)
        Text(
          "Documento: ${preview!['documento']}. Placa: ${preview!['placa']['texto'] ?? preview!['placa']['estado']}. Ano: ${preview!['fabricacao']['numero'] ?? preview!['fabricacao']['estado']}. Dados extraídos para conferência. Autenticidade não verificada.",
        ),
      if (discrepancy != null) Text(discrepancy!),
      if (pdf != null)
        TextButton(
          onPressed: busy ? null : () => setState(discard),
          child: const Text('Cancelar documento'),
        ),
      if (view == _View.detail &&
          preview?['documento'] == 'CRLV' &&
          discrepancy == null &&
          selected?.data != null &&
          !hasUnsavedChanges)
        OutlinedButton(
          onPressed: busy ? null : () => run(attach),
          child: const Text('Confirmar anexo do CRLV-e'),
        ),
    ];
  }

  void _clearVehicleContext() {
    discard();
    selected = null;
    _uncertainRemovalId = null;
    year.clear();
    doors.clear();
    city.clear();
    air = null;
    view = _View.list;
  }

  Future<void> list() async {
    final token = widget.token;
    _clearVehicleContext();
    items = null;
    final refreshed = await widget.api.vehicles(token);
    if (!mounted || widget.token != token) return;
    items = refreshed;
  }

  Future<void> detail(String id) async {
    final token = widget.token;
    final v = await widget.api.vehicle(token, id);
    if (!mounted || widget.token != token) return;
    if (!widget.api.crlvAssisted || (selected != null && selected!.id != id)) {
      discard();
    }
    _uncertainRemovalId = null;
    selected = v;
    year.text = v.data?.year.toString() ?? '';
    doors.text = v.data?.doors.toString() ?? '';
    air = v.data?.air;
    city.text = v.data?.city ?? '';
    view = _View.detail;
    if (v.crlv != null) {
      _loadExistingCrlv(v.id);
    }
  }

  Future<void> _loadExistingCrlv(String vehicleId) async {
    final token = widget.token;
    setState(() {
      existingCrlv = null;
      loadingCrlv = true;
    });
    try {
      final downloaded = await widget.api.downloadVehicleCrlv(token, vehicleId);
      if (!mounted || widget.token != token || selected?.id != vehicleId) {
        return;
      }
      setState(() {
        existingCrlv = downloaded;
        loadingCrlv = false;
      });
    } on DriverFailure catch (e) {
      if (!mounted || widget.token != token || selected?.id != vehicleId) {
        return;
      }
      if (e.status == 401) {
        await widget.expired();
      } else {
        setState(() => loadingCrlv = false);
      }
    } catch (_) {
      if (mounted && widget.token == token && selected?.id == vehicleId) {
        setState(() => loadingCrlv = false);
      }
    }
  }

  Future<void> create() async {
    if (!Vehicle.validPlate(plate.text)) {
      notice = 'Informe uma placa tradicional ou Mercosul válida.';
      return;
    }
    final requested = Vehicle.normalize(plate.text);
    late String id;
    try {
      id = await widget.api.createVehicle(widget.token, requested);
    } catch (e) {
      if (e is DriverFailure && [400, 401, 409, 422, 429].contains(e.status)) {
        rethrow;
      }
      if (!mounted) return;
      await list();
      if (!mounted) return;
      for (final v in items!) {
        if (v.plate == requested) {
          await detail(v.id);
          notice = 'Placa localizada no seu cadastro.';
          return;
        }
      }
      notice = 'Criação sem confirmação. A placa ainda não aparece na lista.';
      return;
    }
    if (!mounted) return;
    view = _View.list;
    items = null;
    await detail(id);
    if (mounted && preview != null && selected?.data == null) {
      year.text = preview!['fabricacao']['numero']?.toString() ?? '';
    }
  }

  Future<void> save() async {
    notice = VehicleData.validate(
      year.text,
      doors.text,
      city.text,
      DateTime.now().year,
    );
    if (notice != null) return;
    if (air == null) {
      notice = 'Informe se há ar-condicionado.';
      return;
    }
    final id = selected!.id;
    try {
      await widget.api.saveVehicle(
        widget.token,
        id,
        VehicleData(
          int.parse(year.text),
          int.parse(doors.text),
          air!,
          city.text,
        ),
      );
      if (!mounted) return;
      view = _View.list;
      items = null;
      await detail(id);
      notice = 'Dados atualizados.';
    } on DriverFailure catch (error) {
      if (error.status != null && error.status! < 500) rethrow;
      if (!mounted) return;
      view = _View.list;
      items = null;
      await detail(id);
      notice = 'Gravação sem confirmação. Confira os dados consultados antes de salvar novamente.';
    }
  }

  void back() {
    if (busy) return;
    if (view == _View.list) {
      widget.back();
    } else {
      run(list);
    }
  }

  @override
  void dispose() {
    for (final c in [plate, year, doors, city]) {
      c.dispose();
    }
    super.dispose();
  }

  Widget number(
    String label,
    TextEditingController c,
    int max,
    IconData icon,
  ) => TextField(
    controller: c,
    enabled: !busy,
    keyboardType: TextInputType.number,
    inputFormatters: [
      FilteringTextInputFormatter.digitsOnly,
      LengthLimitingTextInputFormatter(max),
    ],
    decoration: InputDecoration(labelText: label, prefixIcon: Icon(icon)),
  );
  Future<void> confirmRemove() async {
    final v = selected;
    if (v == null || busy) return;
    if (_uncertainRemovalId == v.id) {
      await run(() => _reconcileRemoval(v, beforeRetry: true));
      return;
    }
    final confirmed = await showDialog<bool>(
      context: context,
      builder: (dialogContext) => AlertDialog(
        title: const Text('Remover veículo'),
        content: Text(
          'O veículo ${v.plate} deixará de aparecer na sua lista de veículos disponíveis. '
          'O recadastro desta placa depende de um procedimento ainda não disponível. '
          'Deseja continuar?',
        ),
        actions: [
          TextButton(
            onPressed: () => Navigator.pop(dialogContext, false),
            child: const Text('Cancelar'),
          ),
          FilledButton(
            onPressed: () => Navigator.pop(dialogContext, true),
            child: const Text('Confirmar remoção'),
          ),
        ],
      ),
    );
    if (confirmed != true || !mounted || selected?.id != v.id) return;
    await run(() => removeAndRefresh(v));
  }

  Future<void> _reconcileRemoval(Vehicle v, {bool beforeRetry = false}) async {
    final token = widget.token;
    try {
      final refreshed = await widget.api.vehicles(token);
      if (!mounted || widget.token != token) return;
      items = refreshed;
      final remaining = refreshed.where((item) => item.id == v.id).toList();
      if (remaining.isEmpty) {
        _clearVehicleContext();
        notice = 'Veículo ${v.plate} removido da sua lista.';
        return;
      }
      _uncertainRemovalId = null;
      selected = remaining.first;
      notice = beforeRetry
          ? 'Veículo ${v.plate} ainda consta na sua lista. Toque em Remover veículo novamente se desejar desvinculá-lo.'
          : 'Não foi possível confirmar a remoção. Lista atualizada.';
    } on DriverFailure catch (error) {
      if (!mounted || widget.token != token) return;
      if (error.status == 401) rethrow;
      _uncertainRemovalId = v.id;
      notice = 'Não foi possível confirmar a remoção nem atualizar a lista. Consulte o estado atual antes de tentar novamente.';
    } catch (_) {
      if (!mounted || widget.token != token) return;
      _uncertainRemovalId = v.id;
      notice = 'Não foi possível confirmar a remoção nem atualizar a lista. Consulte o estado atual antes de tentar novamente.';
    }
  }

  Future<void> removeAndRefresh(Vehicle v) async {
    final token = widget.token;
    try {
      await widget.api.removeVehicle(token, v.id);
    } on DriverFailure catch (error) {
      if (!mounted || widget.token != token) return;
      if (error.status != null && error.status! < 500) rethrow;
      // Resultado incerto (timeout, rede ou 5xx): reconcilia sem repetir DELETE.
      await _reconcileRemoval(v);
      return;
    } catch (_) {
      if (!mounted || widget.token != token) return;
      await _reconcileRemoval(v);
      return;
    }
    if (!mounted || widget.token != token) return;
    _clearVehicleContext();
    items = null;
    final confirmation = 'Veículo ${v.plate} removido da sua lista.';
    try {
      final refreshed = await widget.api.vehicles(token);
      if (!mounted || widget.token != token) return;
      items = refreshed;
      notice = confirmation;
    } on DriverFailure catch (error) {
      if (!mounted || widget.token != token) return;
      if (error.status == 401) rethrow;
      notice =
          '$confirmation Não foi possível atualizar a lista. Toque em Atualizar lista.';
    } catch (_) {
      if (!mounted || widget.token != token) return;
      notice =
          '$confirmation Não foi possível atualizar a lista. Toque em Atualizar lista.';
    }
  }

  @override
  Widget build(BuildContext context) => Theme(
    data: driverAppearance(context),
    child: Builder(builder: page),
  );

  Widget section(List<Widget> children) => Card(
    child: Padding(
      padding: const EdgeInsets.all(16),
      child: Column(
        crossAxisAlignment: CrossAxisAlignment.stretch,
        children: children,
      ),
    ),
  );

  Widget page(BuildContext context) {
    final theme = Theme.of(context);
    final header = DriverPageHeader(
      title: 'Meus veículos',
      back: busy ? null : back,
    );
    return PopScope(
      canPop: false,
      onPopInvokedWithResult: (popped, _) {
        if (!popped) back();
      },
      child: Scaffold(
        body: SafeArea(
          child: Center(
            child: ConstrainedBox(
              constraints: const BoxConstraints(maxWidth: contentWidth),
              child: view == _View.detail
                  ? SingleChildScrollView(
                      padding: const EdgeInsets.all(pageInset),
                      child: Column(
                        crossAxisAlignment: CrossAxisAlignment.stretch,
                        children: [
                          header,
                          Card(
                            child: ListTile(
                              contentPadding: const EdgeInsets.all(16),
                              leading: CircleAvatar(
                                child: Icon(Icons.directions_car_outlined),
                              ),
                              title: Text(
                                selected!.plate,
                                style: theme.textTheme.titleLarge,
                              ),
                              subtitle: Text(
                                'Situação cadastral: ${selected!.status}',
                              ),
                            ),
                          ),
                          const SizedBox(height: 12),
                          section([
                            const Align(
                              alignment: Alignment.centerLeft,
                              child: Icon(Icons.description_outlined),
                            ),
                            Text(
                              selected!.crlv == null
                                  ? 'CRLV ainda não anexado'
                                  : 'CRLV anexado',
                            ),
                            if (pdf == null && manual == null) ...[
                              if (loadingCrlv)
                                const Padding(
                                  padding: EdgeInsets.symmetric(vertical: 8),
                                  child: LinearProgressIndicator(),
                                )
                              else if (existingCrlv != null)
                                DocumentPreview(bytes: existingCrlv!),
                            ],
                            if (pdf == null && manual == null)
                              TextButton.icon(
                                onPressed: busy || hasUnsavedChanges
                                    ? null
                                    : () => run(pickManual),
                                icon: const Icon(Icons.attach_file),
                                label: Text(
                                  selected!.crlv == null
                                      ? 'Anexar CRLV manualmente'
                                      : 'Substituir CRLV manualmente',
                                ),
                              ),
                            if (pdf == null && manual == null)
                              const Text(
                                'Envio manual: JPEG ou PDF de até 4 MiB.',
                              ),
                            if (hasUnsavedChanges && pdf == null)
                              const Text(
                                'Salve os dados técnicos antes do envio manual.',
                              ),
                            if (manual != null) ...[
                              Text(manual!.name),
                              DocumentPreview(bytes: manual!.bytes),
                              FilledButton(
                                onPressed: busy || hasUnsavedChanges
                                    ? null
                                    : () => run(
                                        () => sendAndRefresh(
                                          selected!,
                                          () => widget.api.attachManualCrlv(
                                            widget.token,
                                            selected!.id,
                                            manual!.bytes,
                                          ),
                                        ),
                                      ),
                                child: const Text('Confirmar envio manual'),
                              ),
                              TextButton(
                                onPressed: busy
                                    ? null
                                    : () => setState(() => manual = null),
                                child: const Text('Cancelar envio manual'),
                              ),
                            ],
                            if (manual == null) ...documentActions(),
                          ]),
                          const SizedBox(height: 20),
                          Text(
                            'Dados técnicos',
                            style: theme.textTheme.titleLarge,
                          ),
                          const SizedBox(height: 8),
                          section([
                            if (selected!.data == null)
                              const Text(
                                'Dados técnicos ainda não informados.',
                              ),
                            const SizedBox(height: 12),
                            number(
                              'Ano de fabricação',
                              year,
                              4,
                              Icons.calendar_today_outlined,
                            ),
                            const Divider(height: 18),
                            number(
                              'Quantidade de portas',
                              doors,
                              2,
                              Icons.directions_car_outlined,
                            ),
                            const Divider(height: 18),
                            number(
                              'Código do município (7 dígitos)',
                              city,
                              7,
                              Icons.location_on_outlined,
                            ),
                            const Divider(height: 18),
                            DropdownButtonFormField<bool>(
                              key: ValueKey((
                                selected!.id,
                                selected!.data?.air,
                              )),
                              initialValue: air,
                              decoration: const InputDecoration(
                                labelText: 'Ar-condicionado',
                                prefixIcon: Icon(Icons.ac_unit),
                              ),
                              items: const [
                                DropdownMenuItem(
                                  value: true,
                                  child: Text('Sim'),
                                ),
                                DropdownMenuItem(
                                  value: false,
                                  child: Text('Não'),
                                ),
                              ],
                              onChanged: busy
                                  ? null
                                  : (v) => setState(() => air = v),
                            ),
                          ]),
                          const SizedBox(height: 16),
                          const Text(
                            'Critérios comerciais: ao menos quatro portas e ar-condicionado. A aprovação depende da análise administrativa.',
                          ),
                          const SizedBox(height: 12),
                          FilledButton(
                            onPressed: busy ? null : () => run(save),
                            child: const Text('Salvar dados técnicos'),
                          ),
                          const SizedBox(height: 12),
                          OutlinedButton.icon(
                            onPressed: busy ? null : confirmRemove,
                            icon: const Icon(Icons.delete_outline),
                            label: const Text('Remover veículo'),
                          ),
                          if (busy) const LinearProgressIndicator(),
                          if (notice != null)
                            Semantics(liveRegion: true, child: Text(notice!)),
                        ],
                      ),
                    )
                  : ListView(
                      padding: const EdgeInsets.all(pageInset),
                      children: [
                        header,
                        if (view == _View.list) ...[
                          if (items?.isEmpty == true)
                            const Text('Nenhum veículo cadastrado.'),
                          for (final v in items ?? <Vehicle>[])
                            Padding(
                              padding: const EdgeInsets.only(bottom: 8),
                              child: VehicleCard(
                                vehicle: v,
                                onTap: busy
                                    ? null
                                    : () => run(() => detail(v.id)),
                              ),
                            ),
                          const SizedBox(height: 12),
                          if (items != null)
                            FilledButton(
                              onPressed: busy
                                  ? null
                                  : () => setState(() {
                                      view = _View.create;
                                      plate.clear();
                                      notice = null;
                                    }),
                              child: const Text('Adicionar veículo'),
                            ),
                          TextButton(
                            onPressed: busy ? null : () => run(list),
                            child: const Text('Atualizar lista'),
                          ),
                        ] else if (view == _View.create) ...[
                          section([
                            Center(
                              child: Badge(
                                label: const Icon(
                                  Icons.add,
                                  size: 16,
                                  color: Colors.white,
                                ),
                                backgroundColor: electricBlue,
                                alignment: Alignment.bottomRight,
                                child: const Icon(
                                  Icons.directions_car_outlined,
                                  size: 66,
                                ),
                              ),
                            ),
                            const SizedBox(height: 12),
                            Text(
                              'Adicionar veículo',
                              textAlign: TextAlign.center,
                              style: theme.textTheme.headlineSmall?.copyWith(
                                fontWeight: FontWeight.bold,
                              ),
                            ),
                            const SizedBox(height: 8),
                            const Text(
                              'Cadastre a placa do veículo que você utiliza para dirigir com a FairGO.',
                              textAlign: TextAlign.center,
                            ),
                            const SizedBox(height: 20),
                            TextField(
                              controller: plate,
                              enabled: !busy,
                              autocorrect: false,
                              enableSuggestions: false,
                              inputFormatters: [
                                DigitMask('###-####', plate: true),
                              ],
                              decoration: const InputDecoration(
                                labelText: 'Placa',
                                hintText: 'ABC-1234 ou ABC-1D23',
                                prefixIcon: Icon(Icons.credit_card),
                                helperText: 'Formatos: ABC-1234 ou ABC-1D23.',
                              ),
                            ),
                            const SizedBox(height: 12),
                            FilledButton(
                              onPressed: busy ? null : () => run(create),
                              child: const Text('Cadastrar placa'),
                            ),
                          ]),
                          ...documentActions(),
                        ],
                        if (busy) const LinearProgressIndicator(),
                        if (notice != null)
                          Semantics(liveRegion: true, child: Text(notice!)),
                      ],
                    ),
            ),
          ),
        ),
      ),
    );
  }
}
