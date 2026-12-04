# FairGo Driver

Cliente Android do motorista. A tela inicial, o tema e a navegação funcionam offline. Entrar autentica a conta Driver. Criar conta abre o cadastro inicial em quatro etapas.

## VS Code e Android físico

Use o Flutter **3.50.1 Stable** com Dart **3.14.0**, Java 17, SDK Android 36 e NDK 28.2.13676358. O projeto fixa o Flutter no pubspec. No Windows com 6 GB de RAM, use o aparelho conectado por USB e mantenha o Android Studio fechado. O projeto limita o Gradle a dois workers e heap de 1536 MiB.

Na raiz do repositório, com o Galaxy S10e desbloqueado, depuração USB habilitada e computador autorizado:

```powershell
cd apps/driver
flutter --version
flutter pub get --enforce-lockfile
adb devices -l
flutter devices
code .
```

Selecione o SM-G970F na barra inferior do VS Code e pressione F5. Para passar a origem local pela linha de comando, substitua SERIAL pelo identificador listado no ADB:

```powershell
adb -s SERIAL reverse tcp:8080 tcp:8080
adb -s SERIAL reverse --list
flutter run -d SERIAL --debug --dart-define=FAIRGO_API_ORIGIN=http://127.0.0.1:8080
```

No VS Code, a configuração pessoal de execução pode incluir `"toolArgs": ["--dart-define=FAIRGO_API_ORIGIN=http://127.0.0.1:8080"]`. Se `adb` estiver fora do PATH, use `& "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"` no PowerShell. Ao encerrar, remova o encaminhamento com `adb -s SERIAL reverse --remove tcp:8080`.

## Configuração REST

`FAIRGO_API_ORIGIN` aceita uma origem HTTPS sem caminho, credenciais ou parâmetros. A configuração constrói exclusivamente o prefixo `/api/driver/`. A origem pode ficar ausente para usar a navegação offline. O HTTP local é aceito apenas em debug para `127.0.0.1:8080`. A política Android de debug permite cleartext apenas para esse host. O manifesto principal desabilita cleartext.

Iniciar o backend no computador conforme o [guia do servidor](../../backend/README.md), mantendo o bind em 127.0.0.1. O ADB encaminha a porta HTTP do servidor inteiro por USB. A autorização das rotas administrativas continua no servidor e o app conhece apenas recursos Driver. Não encaminhar a porta do PostgreSQL. Nunca incluir tokens, chaves ou dados pessoais em `--dart-define`.

## Validação

```powershell
dart format --output=none --set-exit-if-changed lib test
flutter analyze --no-pub
flutter test --no-pub
flutter build apk --debug --no-pub --target-platform android-arm64 --dart-define=FAIRGO_API_ORIGIN=http://127.0.0.1:8080
```

O workflow Flutter testa as configurações de origem, a tela inicial, as duas rotas e o retorno. Compila o APK e verifica no pacote a biblioteca ARM64 e a API mínima 29. O workflow existente mantém a regressão do backend e painel.

**Roteiro no Galaxy S10e (Android 10).** Instalar o build desta branch com `flutter run`, conferir o título, as cores, a legibilidade e as ações em retrato e paisagem. Abrir as duas opções e voltar pelo app e pelo botão do sistema. Repetir sem backend e conferir o túnel com `adb reverse --list`. Com uma conta fictícia no banco de homologação, testar login por e-mail e por UUID, senha incorreta, botão de visibilidade, reabertura da área pelo botão Entrar e logout. Desconectar o USB durante uma tentativa e verificar a mensagem. Reconectar antes de validar a revogação no servidor. Manter o aparelho sem emulador.

## Homologação interna do cadastro no Galaxy S10e

Com o backend de homologação em loopback, configure o túnel e execute o app com os comandos USB acima. Toque em Criar conta. Use celular, CPF válido de teste, nome, e-mail e senha fictícios em base isolada. Volte uma etapa e confira os dados. Após confirmar a senha, toque uma vez em Criar minha conta. Confira o número retornado, siga para o login e autentique pelo número. Repita os dados para conferir o conflito genérico. Em uma nova tentativa, interrompa o túnel e confira a mensagem de resultado incerto. Verifique a conta antes de repetir.

### Homologação da PR #30 no Galaxy S10e

Com o backend e o APK desta revisão, use dados fictícios e o túnel USB descrito acima.

1. Digite um CPF válido, cole com e sem pontuação e tente um 12º dígito. Corrija um dígito no meio e apague junto a um ponto. Confira o cursor, a apresentação XXX.XXX.XXX-XX e a rejeição de um verificador inválido.
2. No cadastro, tente senhas de 7, 8, 32 e 33 caracteres e uma confirmação divergente. Confira os olhos dos dois campos e cole uma senha com espaço no início, meio ou fim (inclusive U+00A0) no cadastro e na redefinição. Confira “A senha não pode conter espaços.” e que o texto colado permanece intacto. Teste o login com credencial legada longa com espaços. As homologações físicas das PRs #30 e #31 foram confirmadas pelo responsável no S10e. Volte da etapa de senha e confira que ambos os campos estão vazios e ocultos ao retornar.
3. Entre com uma conta legada cuja senha tenha mais de 32 caracteres. No fluxo interno de recuperação por e-mail, cole o token integral, alterne os três olhos individualmente e redefina a senha. Confira que a sessão anterior é revogada, a nova senha permite login e o logout encerra a sessão.
4. Confira a verificação de e-mail e a legibilidade em retrato e paisagem. Não inclua CPF, senha, token ou conteúdo do e-mail em capturas ou registros de homologação.

### Resultado da homologação física das PRs #30 e #31

- A [PR #30](https://github.com/guihlima96/FairGo/pull/30) teve cadastro, login, verificação de e-mail e recuperação de acesso confirmados pelo responsável.
- A [PR #31](https://github.com/guihlima96/FairGo/pull/31) teve **19 de 19 testes aprovados** no Samsung Galaxy S10e, segundo o responsável. Criação de conta 10/10, recuperação de acesso 6/6 e compatibilidade e regressão 3/3.

Os resultados são de homologação interna. A exposição pública depende da conclusão das pendências [operacionais e de segurança](../../docs/pendencias/operacao-seguranca.md) e [regulatórias](../../docs/compliance/README.md).

## Galaxy S10e — Meus veículos
1. Usar a branch da PR #37 e o roteiro USB acima, com backend e conta fictícia de homologação. Entrar e abrir Meus veículos. Conferir a lista vazia com uma conta nova.
2. Cadastrar uma placa fictícia disponível (formatos ABC-1234 ou ABC-1D23). Conferir o estado retornado, dados técnicos ausentes e CRLV ainda não anexado. Voltar e reabrir a placa para retomar o cadastro.
3. Preencher ano, portas, ar-condicionado e código municipal de sete dígitos usado na homologação. Salvar, voltar e consultar novamente. Editar e conferir a situação devolvida pelo servidor. Conferir teclado, rolagem e leitura em retrato e paisagem.
4. Interromper a conexão durante a criação. Restaurar o túnel e atualizar a lista antes de nova tentativa. Testar conflito com placa existente e expiração da sessão. Sair, entrar com outra conta e confirmar o isolamento.

## DOC-001.2 — CRLV-e em homologação interna

Com o backend no modo padrão (`FAIRGO_CRLV_HOMOLOGACAO` ausente ou `false`), conferir em Meus veículos que o seletor de CRLV-e permanece oculto e o cadastro manual funciona normalmente. Em seguida, habilitar o backend conforme `backend/README.md`, atualizar a lista e usar o túnel USB da seção de execução. Em Meus veículos > Adicionar veículo, testar manual e Selecionar CRLV-e com PDF sintético (`CRLV-E`, `PLACA` e `ANO FABRICACAO`). Cancelar o seletor, selecionar, substituir e descartar; conferir nome, campos e aviso de autenticidade. Confirmar placa, conferir que o anexo permanece bloqueado enquanto houver campos técnicos não salvos, salvar a ficha e confirmar o anexo. Reabrir o veículo e conferir a revisão no Admin (observando que `revisaoCrlv` indica apenas documento cifrado armazenado, podendo vir do envio manual legado ou do fluxo assistido). Em veículo existente, editar um campo técnico sem salvar para validar o bloqueio e repetir com placa e ano divergentes, PDF sem texto, ilegível e acima de 4 MiB. Desconectar o cabo durante cada gravação e consultar lista, ficha e revisão antes de retomar (sem repetição automática de upload). Testar outra conta, revogação, retrato, paisagem e leitor de tela. Desabilitar a análise ao terminar; registrar resultados sem arquivos ou identificadores pessoais.

### Localização na central offline (DRV-001.1)

Na central de motorista aprovado, **Obter localização** solicita uma leitura pontual durante o uso. O Android recebe os pedidos de localização aproximada e precisa juntos. A precisão aproximada é aceita. Com permissão precisa, o aplicativo prefere GPS para funcionar também sem internet. O provedor de rede depende da disponibilidade do aparelho. A consulta expira após 20 segundos e é encerrada ao sair da central ou colocar o app em segundo plano. As coordenadas permanecem transitórias no aparelho.

Homologação no Galaxy S10e: entrar com motorista aprovado, consultar com localização ativada, negar e tentar novamente, bloquear e liberar nas configurações, desativar a localização e repetir. Testar também ao ar livre sem internet após abrir a central e colocar o app em segundo plano durante a busca. A opção de conceder somente precisão aproximada no diálogo deve ser homologada também em Android 12 ou superior.

A implementação usa LocationManager do Android e MethodChannel do Flutter, sem biblioteca adicional. Referências: [permissões durante o uso](https://developer.android.com/develop/sensors-and-location/location/permissions/runtime) e [LocationManager](https://developer.android.com/reference/android/location/LocationManager).

### Documentos pessoais em homologação interna

No Galaxy S10e, use uma conta fictícia e arquivos sintéticos de até 4 MiB.

1. Abra Minha conta → Meus documentos. Confira a situação, os itens obrigatórios e o toxicológico facultativo.
2. Selecione CNH sintética em PDF ou JPEG, confira EAR e informe a validade. Teste cancelar, trocar o arquivo e confirmar. Envie antecedentes e residência. Para toxicológico, selecione JPEG.
3. Em Foto de perfil, fotografe um retrato sintético, confira a prévia, tire outra foto e confirme. Confira a saída por cancelamento. A origem por câmera no app não constitui prova de autenticidade no servidor.
4. No Admin, consulte o mesmo motorista e confira os documentos e a revisão recebida. Registre uma rejeição de teste com orientação pública. Reabra Meus documentos, confira a orientação e substitua o documento afetado.
5. Em uma conta aprovada de teste, substitua um documento e volte ao perfil. Confira o estado pendente no Driver e no Admin. Teste perda de conexão, sessão expirada e arquivo acima do limite. Após resultado incerto consulte a situação antes de reenviar.

### CRLV manual em homologação interna

Em Meus veículos, abra um veículo, toque em **Anexar CRLV manualmente**, selecione um JPEG ou PDF sintético de até 4 MiB e confira o nome antes de confirmar. Para trocar o arquivo antes do envio, cancele e selecione outro. Quando já houver revisão, use **Substituir CRLV manualmente**. Confira a situação retornada e a nova revisão no Admin. Se a conexão cair, confira a revisão antes de repetir. O envio manual funciona com a análise assistida desativada e não verifica autenticidade.

### MAP-001.0 — Cartografia de homologação

A central combina o serviço pontual DriverLocation com Leaflet 1.9.4 (BSD-2-Clause) empacotado no APK e WebView do Android. O componente cartográfico recebe apenas latitude, longitude e indicação de precisão em memória. Perfil e sessão ficam no Flutter. O marcador usa um círculo vetorial. Atribuição e link de direitos autorais permanecem visíveis no mapa.

A escolha reutiliza a stack Flutter/Android API 29, evita chaves de SDK comercial e permite reutilizar os arquivos HTML/JS em outras superfícies. O custo de renderização inclui uma WebView enquanto a central estiver aberta. O mapa raster carrega os blocos visíveis sob demanda e aproveita o cache HTTP do Android. Medição de memória e fluidez no S10e pendente. MapLibre com mapas vetoriais exigiria configurar estilo e origem de dados. Um SDK comercial acrescentaria gestão de chave e condições de faturamento.

Na homologação, a camada padrão usa HTTPS em tile.openstreetmap.org, identificação FairGoDriver e atribuição aos colaboradores do OpenStreetMap (ODbL). Não há contratação nem cobrança configurada. O serviço comunitário tem capacidade limitada, política de uso e ausência de SLA. Antes de exposição pública, dimensionar a carga e aprovar uma origem sustentável. Não realizar pré-carregamento nem download em massa. O provedor recebe o IP e os índices dos blocos da região visualizada, inclusive ao centralizar. A posição do marcador permanece local. Offline operacional permite navegar com internet. Sem conectividade, áreas fora do cache podem ficar indisponíveis. A interface oferece nova tentativa e mantém acesso ao perfil.

Homologação no S10e: entrar como motorista aprovado, conferir o título e a atribuição em retrato e paisagem, ampliar, arrastar, obter a posição e recentralizar. Negar permissão e navegar. Interromper a rede e mover para uma região fora do cache, testar o acesso ao perfil e repetir após reconectar. Usar localização fictícia nos testes automatizados.

Referências: [Leaflet](https://leafletjs.com/), [atribuição e licença OSM](https://www.openstreetmap.org/copyright), [política de tiles](https://operations.osmfoundation.org/policies/tiles/).

Capturas do componente em Chromium, com posição sintética: [São José dos Campos](../../docs/capturas/mapa-posicao.webp) e [indisponibilidade de tiles](../../docs/capturas/mapa-indisponivel.png). As imagens do teste de widget Flutter representam a composição da central; a WebView Android requer homologação física.

### MAP-001.1 — PoC isolada MapLibre Native

A PoC isolada do MapLibre Native Android SDK (`org.maplibre.gl:android-sdk:11.11.0`) preserva integralmente o Leaflet padrão e só é ativada explicitamente com `--dart-define=FAIRGO_MAP_POC=maplibre` no `flutter run` ou `flutter build`. O estudo comparativo completo (Leaflet vs MapLibre GL JS vs MapLibre Native, `maplibre` vs `maplibre_gl`, compatibilidade JDK 17 / API 29, fornecedores de tiles e estudo futuro de OSRM) está em [estudo-cartografia-maplibre.md](../../docs/estudo-cartografia-maplibre.md).
