# Design System FAIRGO — UI-001.1

A referência executável é o [ThemeData](../apps/driver/lib/core/theme.dart). Material 3 e Roboto preservam a linguagem da tela de abertura. O símbolo F continua desenhado em DriverMark com a mesma geometria.

| Papel | Aplicação |
|---|---|
| #101A2C e #14233E | Fundo e superfícies de cartões/campos |
| #1854DF e #FFFFFF | Ação primária preenchida e seu texto |
| #679BFF | Foco, ícone veicular, ações em fundo escuro e detalhe do símbolo |
| #B9C6DA | Contorno de controle em repouso |

O título de marca usa displaySmall de 40; a placa usa titleLarge, a situação usa labelLarge e os detalhes usam corpo Material. Preservar escalonamento do sistema. No piloto, usar 24 de margem externa, 16 no cartão, 8 ou 12 entre grupos, raio 14 e largura de conteúdo até 600 pontos lógicos. Botões preenchidos e de contorno têm altura mínima 54; controles Material usam alvos de toque regulares. O cartão inteiro abre o detalhe.

| Componente | Consumidores e estados |
|---|---|
| FilledButton e OutlinedButton | Abertura, acesso, cadastro e veículos. Ação disponível, pressionada, foco e desabilitada pelo callback nulo. |
| TextField e InputDecorationTheme | Cadastro, recuperação e dados veiculares. Contorno de repouso, foco realçado e texto de orientação. SensitiveField acrescenta visibilidade individual e rótulo acessível. |
| Card e VehicleCard | Superfície genérica no tema; placa, situação, dados técnicos e revisão de CRLV pertencem ao Driver. Ausência de dados e documento são informadas por escrito. |
| AppBar, SafeArea, ListView | Cabeçalho, retorno e rolagem. Formulário veicular usa largura limitada e área disponível acima do teclado. |
| LinearProgressIndicator e mensagens | Operação em andamento bloqueia reenvio. Lista vazia tem mensagem própria. Validação e confirmação usam texto em região semântica viva. |

Antes do piloto, a lista mostrava placa e situação em ListTile; dados técnicos e CRLV exigiam abrir o detalhe. Agora a placa lidera o cartão e os dados já devolvidos na consulta ficam visíveis. [Comparação ilustrativa antes e depois](design-system-veiculos.svg). O desenho usa dados fictícios e não representa captura de aparelho.

Para Passenger e Recharge, reutilizar primeiro papéis do tema e controles Material. Apenas extrair widget genérico quando houver consumidores concretos. Manter sessão, API, modelo Vehicle e elegibilidade fora do tema. Futuro seletor documental deve identificar tipo permitido e arquivo selecionado; prever cancelar, progresso com descrição acessível, erro recuperável e revisão antes de confirmar.

## Homologação no Galaxy S10e

1. Com conta de homologação, abrir Meus veículos vazia, adicionar placa e voltar. Conferir marca, contraste, foco, mensagens e resposta ao toque.
2. Comparar cartão incompleto e cartão com dados técnicos com a resposta do detalhe. Verificar placa, situação, CRLV e texto sem corte em retrato e paisagem.
3. Com teclado aberto, editar o último campo, rolar até salvar, testar entrada inválida e confirmar a mensagem de sucesso. Repetir com fonte ampliada.
4. Ativar TalkBack, navegar em ordem pelo cartão, botão de retorno, campos e ação de salvar. Conferir que o estado é compreensível pela fala e que o toque no cartão abre o veículo correto.
5. Reavaliar a adequação ao layout proposto na PR #37 após esta homologação. A validação física de sessão expirada ou revogada continua registrada separadamente.

## DOC-001.2 — CRLV-e em homologação interna

Na área Meus veículos, os cartões da listagem permanecem os da UI-001.1 e o fluxo assistido fica oculto enquanto o backend informar indisponibilidade (`X-FairGo-Crlv-Assistido: false`), preservando o preenchimento manual. Quando habilitado, um botão de texto abre o seletor nativo; a prévia apresenta nome do arquivo, campos e origem dos valores; alterações técnicas não salvas exibem orientação e impedem a confirmação até o salvamento; o botão contornado confirma a anexação. Comparar no S10e retrato e paisagem com a listagem da PR #39. Comparação física desta versão pendente.

## UI-002.1 — Painel FairGo Admin

O painel administrativo em `/admin/index.html` aplica os mesmos papéis cromáticos (`#101A2C` fundo, `#14233E` superfície de cartões e campos, `#1854DF` ação primária, `#679BFF` foco e realce, `#B9C6DA` contornos e textos auxiliares) e raio de `14px`, com folha de estilos extraída para `/admin/painel.css`. A grade responsiva organiza cabeçalho com símbolo F, barra de acesso, menu lateral com fila administrativa por estado e consulta por UUID, e área de análise com grade documental, visor integrado, conferência visual de identidade, decisão cadastral e histórico. IDs, seletores e comportamento JavaScript permanecem preservados.

## Central do motorista aprovado

A área reservada ao mapa ocupa o corpo da tela sobre superfície neutra. Offline é um indicador sem ação. A barra reúne marca, perfil, veículos e saída com rótulos acessíveis. O perfil preserva os controles cadastrais existentes.

### MAP-001.0 — Mapa da central

A cartografia padrão OpenStreetMap ocupa o corpo da central. Offline indica a disponibilidade operacional. Perfil, veículos e saída permanecem na barra superior, com o título ajustado à largura disponível. A posição aparece apenas após consulta autorizada. A localização aproximada recebe identificação própria. Recentralizar usa a última posição obtida nesta tela. A referência inicial é São José dos Campos.

### MAP-001.2 — Central nativa

A central usa MapLibre Native com o estilo Liberty em Hybrid Composition (`AndroidViewSurface`), sob a premissa de não haver ancestral scrollável envolvendo `DriverMap`: `gestureRecognizers: const {}` encaminha arraste e pinça diretamente ao `MapView` enquanto sobreposições no `Stack` (`Offline`, banner de erro e controles inferiores) mantêm o toque próprio. O posicionamento inicial usa `moveCamera` e a recentralização explícita usa `animateCamera`, preservando deslocamentos manuais do motorista. Falhas de carregamento apresentam a opção de tentar novamente mantendo o acesso ao perfil.

## UI-004.0 · Entrar

O login acompanha a aparência clara ou escura do Android. Para homologar no S10e, abra Entrar, alterne o modo em Configurações → Visor e compare o cabeçalho horizontal, os campos com rótulos externos, a ação azul e o link de recuperação. O rótulo corresponde ao contrato vigente de número de cadastro ou e-mail. O retorno usa a navegação do sistema.

Modelos aprovados: [diurno](https://chatgpt.com/library?file_id=libfile_a398b227bfe08191b38c62afadcbfcf9&account_id=personal) e [noturno](https://chatgpt.com/library?file_id=libfile_8b80b19394088191a6694a7c5561db72&account_id=personal).

## UI-004.1 · Minha conta

O responsável confirmou a homologação física de Entrar (PR #62) no Galaxy S10e. Minha conta reutiliza os temas e a marca horizontal daquela entrega. O cartão apresenta celular e e-mail separadamente conforme /me. E-mail pendente mantém a ação de verificação. Para homologar, alterne o modo do Android, confira os dois contatos, abra e volte de Documentos e Veículos, retorne ao mapa quando aprovado e teste Sair.

Modelos aprovados: [diurno](https://chatgpt.com/library?file_id=libfile_88242f64cd208191856c5303ce3a8e0f&account_id=personal) e [noturno](https://chatgpt.com/library?file_id=libfile_d6171e36e00c81918773c0b6122e2aab&account_id=personal).

## UI-004.2 · Meus documentos

Em 07/12/2026, o responsável homologou Minha conta (UI-004.1, PR #63) no Samsung Galaxy S10e. Os 9/9 testes passaram sem ressalvas nos cenários avaliados.

Meus documentos acompanha a aparência do sistema e compartilha cabeçalho, marca e estilo dos cartões com Minha conta. O resumo apresenta a situação cadastral e a orientação pública retornadas pela API. A lista identifica cada tipo, obrigatoriedade e presença de revisão atual. Enviado indica o recebimento do arquivo.

## DOC-002.3 · Pré-visualização antes do envio

Em 07/12/2026, o responsável aprovou os 11/11 testes físicos da PR #64 (UI-004.2) no Samsung Galaxy S10e, sem ressalvas nos cenários avaliados.

Documentos pessoais e CRLV manual ou assistido oferecem uma prévia local dos bytes selecionados. Use a pinça para ampliar e as setas para mudar de página. O envio continua exigindo confirmação. A prévia permite conferir a legibilidade; autenticidade e decisão administrativa seguem seus fluxos próprios.

Android API 29: PdfRenderer e BitmapFactory em serviço isolado sem permissões. Uma renderização por vez, prazo de 12 segundos, entrada de até 4 MiB e raster de até 1200 pixels no lado maior. Os arquivos temporários perdem o nome antes da escrita. A troca do arquivo e o fechamento descartam a imagem anterior. A análise assistida do CRLV continua no backend FAIRGO; a prévia é local.

## UI-004.3 · Meus veículos

Em 07/12/2026, no Samsung Galaxy S10e (Android API 29), o responsável aprovou os 24/24 testes físicos da PR #65 sem ressalvas e validou o HOM-006.1 após a correção da PR #66. Durante a autorização administrativa de reenvio de documentos, revalidou também a preservação das caixas de conferência documental da PR #56. Estes resultados registram homologação física dos cenários avaliados; a auditoria independente de segurança é uma atividade separada.

Lista, cadastro de placa e detalhe acompanham o tema do sistema e reutilizam o cabeçalho e os cartões compartilhados. O ícone genérico representa o veículo. Em 07/12/2026, o responsável homologou a PR #67 no Samsung Galaxy S10e, Android API 29. Foram aprovados 4/4 cenários de identidade visual, 7/7 de cadastro e listagem, 6/6 de dados técnicos e 7/7 de CRLV e estabilidade: 24/24, sem ressalvas.

## UI-004.4 · Boas-vindas

A tela inicial acompanha a aparência do sistema. A marca vertical usa o mesmo símbolo em fita e wordmark dos cabeçalhos horizontais. O conteúdo fica centralizado e permite rolagem em telas menores ou com fonte ampliada. Entrar e Criar conta mantêm as rotas existentes. O responsável homologou a PR #68 no Galaxy S10e (Android API 29), com 13/13 cenários aprovados, sem ressalvas.

Referências aprovadas: [diurna](https://chatgpt.com/library?file_id=libfile_66c46a2c3e648191a76da51e0df7b5bc&account_id=personal) e [noturna](https://chatgpt.com/library?file_id=libfile_657c3dcea2d881919c18fcdb215e09e1&account_id=personal).

## UI-004.4 · Central cartográfica — estado Offline

A central do motorista aprovado acompanha os temas diurno e noturno (`driverLightAppearance` e `driverDarkAppearance`) e reutiliza o cabeçalho `LoginBrand`. A barra superior reúne marca, `Destino` e `Notificações`; o corpo principal exibe o `DriverMap` em `MapLibre Native` (Hybrid Composition) com botões flutuantes de `Emergência` e `Obter localização` / `Recentralizar`; o painel inferior apresenta `Você está offline` e o botão `Ficar online`; e a barra de navegação inferior reúne `Mapa`, `Ganhos` e `Conta`.

Funcionalidades ainda não implementadas no backend (`Ficar online`, `Ganhos`, `Destino`, `Notificações` e `Emergência`) mantêm o estado `Offline` e exibem aviso explícito de indisponibilidade, sem simular ganhos, demanda, notificações ou solicitações de corrida. `HOM-007.1` permanece registrada como investigação independente.

**Homologação física no Galaxy S10e (Android 10 / API 29):**
1. Alternar modo claro e escuro no Android e comparar cabeçalho, painel inferior, barra de navegação e controles flutuantes com as referências aprovadas (sem simular demanda/ganhos).
2. Testar retrato, paisagem e fonte ampliada verificando ausência de cortes ou overflow.
3. Obter localização precisa e aproximada, validar recentralização, arraste/pinça sobre o mapa e mensagens de erro/expiração sem desmontar a superfície.
4. Tocar em `Ficar online`, `Ganhos`, `Destino`, `Notificações` e `Emergência` confirmando preservação do estado `Offline` e mensagens de indisponibilidade.
5. Navegar para `Conta` → `Meus documentos` / `Meus veículos` → retorno ao mapa, testar segundo plano/retomada e `Sair`.
