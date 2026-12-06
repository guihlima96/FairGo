# ARQ-803.0.1 — Reavaliação Arquitetural e Planejamento Incremental

**Base analisada:** `main`, commit `69764dd` (pós-PR #57).  
**Escopo:** entrega exclusivamente documental, sem refatorações de código, alterações de API, esquema PostgreSQL, dependências ou workflows.

---

## 1. Verificação da base e dos workflows pós-PR #57

- **Commit na `main`:** `69764dd` (`UI-003.0 — Datas e calendário do Driver em português brasileiro (#57)`).
- **Workflow `FairGo Driver Flutter` (run `47687599822`):** **aprovado** em `69764dd`.
- **Workflow `Testes do FairGo Admin` (run `47687599805`):** **reprovado** em `69764dd` durante `test_painel.py` (`Ran 2 tests in 398.926s, FAILED (errors=1)` com `urllib3.exceptions.ReadTimeoutError: Read timed out (read timeout=120)` no WebDriver). Os runs anteriores pós-PR #56 (`47669181729`) e pós-PR #55 (`47396018495`) haviam sido aprovados.

### Evolução relevante das PRs #37 a #57
- **#37–#41:** veículos no Flutter, protótipo e homologação assistida de CRLV-e (`DOC-001.1` / `DOC-001.2`), Design System `UI-001.1` e upgrade do backend para **Java 25** (`0b8465c`).
- **#43:** consolidação da auditoria técnica [`AUD-001.0`](auditoria/AUD-001.0.md).
- **#44–#46 (`SEC-001.1`–`SEC-001.3`):** semáforo PBKDF2 (`DerivacaoLimitada`), cotas/sanitização em `ContatoDriver` (`TentativasContato`, `ErrosEntradaDriver`), cota de uploads manuais (`TentativasUpload`), limite de sessões simultâneas (`LimiteSessoes`) e contenção `401` Admin por origem (`TentativasAdmin`).
- **#47 (`UI-002.1`):** extração de `painel.css` e remoção de estilos inline em `admin/index.html` (sem cabeçalhos CSP HTTP no servidor).
- **#48–#51:** central offline (`DRV-001.0`), localização pontual (`ForegroundLocation`, `DRV-001.1`), documentos pessoais (`DocumentsPage`, `DOC-002.1`) e CRLV manual no app (`DOC-002.2`).
- **#52–#55 (`MAP-001.0`–`MAP-001.2`):** integração inicial com Leaflet, estudo comparativo + PoC MapLibre e consolidação definitiva do **MapLibre Native Android SDK** (`org.maplibre.gl:android-sdk:11.11.0`) com `MapSurfaceLifecycle` e `CartografiaDriver`, removendo o Leaflet.
- **#56–#57 (`ADM-001.0`, `UI-003.0`):** preservação de conferências documentais após conferência de identidade no painel e calendário/datas pt-BR (`DriverDate`, `DriverDatePicker`).

---

## 2. Diagnóstico arquitetural atualizado e revisão de acoplamentos

### 2.1 Backend (`backend/src/main/java/br/fairgo/`)
O backend permanece um **monólito modular** em Java 25, Spring Boot `3.5.7`, `JdbcTemplate` e PostgreSQL, mas concentra **35 classes** no pacote raiz `br.fairgo` (contra 14 distribuídas nos subpacotes `documentos`, `notificacoes`, `seguranca` e `veiculos`).

| Componente | Acoplamento observado | Impacto arquitetural |
|---|---|---|
| `ContaDriver` | Mistura controlador REST, parsing/validação HTTP, SQL de `usuarios`/`contas_driver`/`sessoes_driver`, derivação PBKDF2 e reserva/devolução de cotas. | Impede extração de `ARQ-803.3` e dificulta testes unitários sem banco (`TST-01`, `ACP-01`). |
| `CadastroVeiculoDriver` | Injeta `CadastroCompartilhado`, `JdbcTemplate` direto (consultas SQL de veículos) e `AnaliseCrlvDriver` (para ler cabeçalho `X-FairGo-Crlv-Assistido`). | Acoplamento controlador-a-controlador (`ACP-03`) e mistura de camada HTTP com SQL. |
| `AnaliseCrlvDriver` | Concentra endpoint HTTP, chave HMAC efêmera em memória, leitura multipart, regra de negócio CRLV e acesso direto a `JdbcTemplate`. | Impede reuso limpo da análise em outros fluxos e força duplicação de extração na confirmação (`DUP-03`). |
| `ProcessoPdf` e `PdfSeguro` | `ProcessoPdf` (superclasse abstrata) referencia diretamente `PdfSeguro.Ocupado`, `PdfSeguro.SaidaExcedida` e `PdfSeguro.class` (`ACP-05`), e `PdfSeguro`/`TextoPdf` duplicam limites/validação (`DUP-02`). | Ciclo entre classe base e subclasse dentro de `br.fairgo.documentos`. |

### 2.2 Cliente Flutter e camada nativa Android (`apps/driver/`)
O cliente mantém **Flutter 3.50.1 / Dart 3.14.0** e **Java 17 / Android API 29** no build Android.

| Componente | Organização e acoplamento observado | Impacto arquitetural |
|---|---|---|
| `DriverApi` (`lib/core/driver_api.dart`, 13,7 KB) | Classe única com transporte `dart:io` (`HttpClient`), construção manual de `multipart/form-data`, mapeamento de erros HTTP e DTOs inline (`crlvAssisted` mutável na instância). | Dificulta evolução para Passenger/Recharge e testes isolados (`ACP-04`). |
| `LoginPage` (`login_page.dart`, 10,3 KB) | Gerencia sessão, timer de expiração, `WidgetsBindingObserver` e navegação condicional por flags booleanas (`viewingProfile`, `viewingVehicles`, `viewingDocuments`). | Acopla estado de sessão à árvore de telas (`ACP-04`). |
| `VehiclesPage` (`vehicles_page.dart`, 19,2 KB) | Controla 3 sub-visões (`list`, `create`, `detail`), 4 `TextEditingController`s, estado CRLV assistido/manual e chama `MethodChannel('br.fairgo.driver/pdf')` diretamente (contornando `document_picker.dart`). | Maior componente do app; duplica canal de seleção documental e mistura UI com estado de negócio. |
| `DocumentsPage` (`documents_page.dart`, 10,0 KB) | Usa `document_picker.dart` e `DriverDate`/`DriverDatePicker`, mas mantém estado e reconciliação de falhas acoplados à tela. | Menor risco imediato, mas segue padrão monolítico por página. |
| `MainActivity.java` (194 linhas) | Acumula ciclo de localização (`ForegroundLocation`), câmera (`CAMERA`), seleção SAF em `new Thread(...)` sem timeout (`VUL-06`), armazenamento AES-GCM de sessão sem auto-recuperação (`VUL-06`) e registro de `DriverMap`. | Ponto único de fragilidade de segurança e ciclo de vida Android. |

---

## 3. Adoção definitiva do MapLibre Native (`MAP-001.2`) e fronteiras

A PR #55 (`06fa429`) consolidou o **MapLibre Native Android SDK (`11.11.0`)** diretamente via `PlatformView` (`AndroidView` + `MethodChannel`), removendo o Leaflet e preservando **JDK 17** no build Android (evitando a exigência de JDK 21 dos pacotes `maplibre` 0.4.1 e `maplibre_gl` 0.28.1).

**Fronteiras de responsabilidade definidas:**
- **Flutter (`DriverMap`, `lib/features/central/driver_map.dart`):** layout, painel de localização (`LocationPanel`), botão de recentralização, overlay de erro de estilo e consumo do `MethodChannel` (`showFix`, `styleFailed`, `retryStyle`).
- **Camada nativa Android (`DriverMap.java`, `MapSurfaceLifecycle.java`, `CartografiaDriver.java`):** ciclo de vida seguro da superfície (`start/resume/pause/stop/destroy` desacoplado da `Activity`), aviso de memória (`ComponentCallbacks`), câmera, camadas GeoJSON (`CircleLayer`) e URI de estilo (`CartografiaDriver.ESTILO`).
- **Pendência arquitetural cartográfica:** `CartografiaDriver.ESTILO` ainda aponta diretamente para `https://tiles.openfreemap.org/styles/liberty` (serviço comunitário sem SLA); para operação comercial, substituir por configuração de ambiente apontando para **Protomaps (PMTiles)** ou **Martin** próprios.

---

## 4. Preparativos para tempo real, roteamento, disponibilidade e despacho

Sem implementar OSRM, PostGIS ou WebSocket nesta etapa, a arquitetura futura deve respeitar quatro fronteiras no monólito modular:
1. **Localização em tempo real:** substituir `ForegroundLocation` pontual por serviço em primeiro plano explícito com consentimento e canal dedicado (WebSocket autenticado com token de sessão Driver válido ou endpoint REST de telemetria em lote com janela curta), sem gravar histórico bruto contínuo fora da finalidade operacional.
2. **Roteamento e distância (OSRM):** manter o **OSRM (BSD-2-Clause, MLD)** atrás do backend Java/Spring Boot (nunca exposto diretamente ao app). O backend consulta distância/tempo/polilinha para cálculo tarifário e cancelamentos e devolve apenas a geometria necessária para o `LineLayer` do MapLibre.
3. **Disponibilidade e despacho:** separar o estado cadastral (`aprovado`) do estado operacional (`online/em_corrida/indisponivel`) e da escolha do veículo ativo (`PA-08`), usando PostgreSQL transacional para reserva exclusiva de oferta (evitando duplo aceite) antes de qualquer extração de serviço.
4. **Geoespacial:** avaliar necessidade de **PostGIS** apenas quando consultas espaciais por raio/região no banco superarem a indexação simples por bounding box / geohash no PostgreSQL.

---

## 5. Identidade universal e migrações versionadas

- **Identidade universal ([`identidade-conceitual.md`](identidade-conceitual.md)):** antes de iniciar `FairGo Passenger` ou `FairGo Recharge`, separar `PESSOA`, `CONTA_CONSUMIDOR` e `PERFIL` (com `sessoes` vinculadas a conta + perfil), preservando os UUIDs públicos de `usuarios` e o contexto AAD do `Cofre` (`titular:tipo:formato`). Depende da resolução prévia de `INC-03` (cadastros legados sem `contas_driver`) e decisão de produto sobre unicidade de celular (`VUL-07`).
- **Migrações versionadas (`OS-07`):** a convivência entre `spring.sql.init` (`schema.sql`, `validacao.sql`, `driver.sql`, `identidade.sql`) e `backend/migrations/reg-001-3.sql` exige ensaio formal de **baseline Flyway** em cópia restaurada antes de evoluir o esquema para identidade multi-perfil ou despacho, mantendo `SPRING_SQL_INIT_MODE=never` em produção.

---

## 6. Matriz de Reavaliação dos Achados (`AUD-001.0` + Novos Achados)

> Critério de estado: achados de segurança só são marcados como **Resolvido em código** quando há PR integrada com testes automatizados aprovados; pendências de calibração operacional/auditoria ou ausência de evidência mantêm o achado aberto/parcial.

### 6.1 Resumo quantitativo (base `69764dd`)
- **Resolvidos integralmente:** **1** (`GOV-03`)
- **Resolvidos em código (pendente calibração/auditoria operacional):** **3** (`VUL-01`, `VUL-02`, `VUL-04`)
- **Parcialmente resolvidos:** **6** (`VUL-03`, `DUP-04`, `GOV-01`, `GOV-02`, `GOV-05`, `INC-06` — este último com `paths` ainda incompleto)
- **Vigentes / Pendentes:** **27** (`VUL-05`, `VUL-06`, `VUL-07`, `REG-01`..`REG-05`, `INC-01`..`INC-05`, `DUP-01`..`DUP-03`, `ACP-01`..`ACP-05`, `TST-01`..`TST-05`, `GOV-04`)
- **Novos achados identificados pós-PR #43:** **3** (`NOV-01`, `NOV-02`, `NOV-03`)

### 6.2 Achados que mudaram de estado após a PR #43

| ID | Estado na PR #43 | Estado em `69764dd` | Evidência objetiva |
|---|---|---|---|
| `VUL-01` | Parcialmente mitigado | **Resolvido em código** *(calibração/auditoria pendentes)* | PR #45 (`6e0c7f3`): `TentativasContato` (origem/global) e `ErrosEntradaDriver` em `ContatoDriver`. |
| `VUL-02` | Vigente | **Resolvido em código** *(calibração/auditoria pendentes)* | PR #44 (`e8e7913`): `DerivacaoLimitada` com semáforo PBKDF2 em `SegurancaDriver`. |
| `VUL-03` | Vigente | **Parcialmente resolvido** | PR #47 (`a0660d4`): `painel.css` extraído e `index.html` sem inline; faltam cabeçalhos HTTP `Content-Security-Policy` e `Referrer-Policy`. |
| `VUL-04` | Parcialmente mitigado | **Resolvido em código** *(calibração/auditoria pendentes)* | PR #46 (`7c6b6eb`): `TentativasUpload` (20/15min), `LimiteSessoes` (3) e `TentativasAdmin` (20/5min). |

*(Todos os demais 33 achados da [`AUD-001.0`](auditoria/AUD-001.0.md#31-índice-rápido-dos-37-achados) permanecem no mesmo estado ali registrado, inclusive `VUL-06` em `MainActivity.java` linhas 78 e 190, `REG-02` com `AccessPage` ainda presente, `INC-06` com `.vscode/settings.json`, `aboutme` e `fairgo-regras-aprovadas.patch` na raiz, e `TST-01`..`TST-05`.)*

### 6.3 Novos achados pós-PR #43 (`69764dd`)

| ID | Gravidade | Descrição e evidência | Encaminhamento |
|---|---|---|---|
| `NOV-01` | Alta | Falha no workflow `Testes do FairGo Admin` pós-merge da PR #57 (run `47687599805`) por `ReadTimeoutError (read timeout=120)` no Selenium em `test_painel.py`. | Estabilizar sincronização/esperas de `test_painel.py` (`TST-05`) em PR imediata. |
| `NOV-02` | Média | `CartografiaDriver.ESTILO` fixa URL comunitária (`tiles.openfreemap.org`) sem configuração por ambiente/SLA, e `MainActivity.java` acumula responsabilidade de câmera, SAF, sessão e registro do mapa. | Parametrizar estilo cartográfico por ambiente e desacoplar serviços Android de `MainActivity`. |
| `NOV-03` | Baixa | `VehiclesPage` invoca `MethodChannel('br.fairgo.driver/pdf')` diretamente (linha 99) em vez de reutilizar `document_picker.dart`, duplicando tratamento de erro/canal usado em `DocumentsPage`. | Unificar seleção de PDF/imagem via `document_picker.dart` junto à revisão de `ACP-04`. |

---

## 7. Catálogo atualizado de componentes reutilizáveis

| Componente / Pacote | Papel reutilizável (Passenger / Recharge) | Política específica mantida isolada |
|---|---|---|
| `br.fairgo.documentos` (`FormatoDocumento`, `JpegSeguro`, `PdfSeguro`, `CifraDocumental`) | Sanitização em bytes e AES-256-GCM com AAD fornecido pelo chamador. | `Cofre` mantém tipos de mobilidade e AAD histórico. |
| `br.fairgo.seguranca` (`ProvaCodigo`, `DerivacaoLimitada`) | Geração/prova HMAC-SHA256 de códigos e controle de paralelismo PBKDF2 por JVM. | Prazo, tentativas e canais pertencem aos fluxos consumidores. |
| `ControleTentativas` | Janelas fixas atômicas no PostgreSQL (`limites_driver`) com devolução controlada. | `TentativasDriver`, `TentativasContato`, `TentativasUpload`, `TentativasAdmin` definem cotas próprias. |
| `LimiteSessoes` | Corte determinístico de sessões excedentes (`expira_em DESC, digest DESC`) sob lock. | Validade (8 h) e vínculo de perfil pertencem ao consumidor. |
| `br.fairgo.notificacoes` (`EmailAdapter`, `SmsAdapter`, `Mensagem`, `Resultado`) | Contratos de entrega desacoplados por canal. | `EntregaDriver` e allowlist `EmailHomologacao` pertencem ao Driver/homologação. |
| `EmailCadastro.normalizar` / `ElegibilidadeVeicular` / `TokenOpaco` | Normalização canônica, regra pura de elegibilidade e tokens opacos SHA-256. | Persistência, prefixos e parâmetros municipais ficam nos serviços. |
| Flutter `shared/` (`SensitiveField`, `InputMask`, `DriverDatePicker`) e `MapSurfaceLifecycle` | Máscaras, seletor pt-BR, campo sensível e ciclo de vida seguro de `MapView` nativo. | `DriverApi`, rotas, `CartografiaDriver.ESTILO` e telas pertencem ao Driver. |

---

## 8. Roadmap incremental em pequenas PRs independentes

| Ordem | PR prevista | Foco e achados cobertos | Dependências | Risco principal | Critérios de aceite objetivos |
|---:|---|---|---|---|---|
| **1ª** | `fix/vul-06-android-saf-sessao` | **Segurança Android (`VUL-06`)**: timeout e lifecycle seguro na leitura SAF + auto-recuperação de `driver-session` corrompido em `MainActivity.java`. | Nenhuma | Quebra de restauração de sessão legítima no S10e. | Arquivo truncado/tag inválida é removido retornando `null`; leitura SAF lenta expira sem travar UI; CI Flutter verde. |
| **2ª** | `fix/tst-05-painel-timeout` | **Estabilidade do CI Admin (`NOV-01`, `TST-05`)**: eliminar `ReadTimeoutError` no Selenium em `test_painel.py`. | Nenhuma | Flakiness mascarada por aumento cego de timeout. | `Testes do FairGo Admin` verde em execuções repetidas sem esperas fixas acopladas a `15s`. |
| **3ª** | `fix/inc-01-02-03-integridade-cadastral` | **Integridade cadastral (`INC-01`, `INC-02`, `INC-03`)**: validar `identidade_motorista_atual` na aprovação, remover uso/referência à coluna legada e tratar motorista Admin sem `contas_driver`. | Decisão de produto sobre corte `DIVERGENTE`/`CONFERE` | Rejeição inesperada de cadastros legados. | Aprovação bloqueada (422) sem parecer `CONFERE` vigente; testes integrados em `test_validacao.py` e `test_driver.py`. |
| **4ª** | `fix/vul-03-csp-admin` | **Cabeçalhos CSP Admin (`VUL-03`)**: adicionar `Content-Security-Policy` e `Referrer-Policy` no backend para `/admin/**`. | 2ª PR (CI Admin verde) | Bloqueio de imagens JPEG/PDF no `painel.js`. | Headers validados em `test_validacao.py` e fluxo visual aprovado em `test_painel.py`. |
| **5ª** | `chore/ci-sha-higiene` | **Higiene e CI (`VUL-05`, `INC-06`, `GOV-01`)**: fixar actions por SHA-40, ampliar `paths:` do workflow Flutter, remover `.vscode/settings.json` e residuais da raiz. | Nenhuma | Bloqueio de PRs por filtro de path. | Workflows aprovados com SHAs imutáveis; raiz limpa. |
| **6ª** | `refactor/arq-803-3-organizacao-backend` | **Modularização Backend (`ARQ-803.3`, `ACP-01`..`ACP-05`, `DUP-01`..`DUP-03`, `INC-05`)**: extrair caso de uso de login, quebrar ciclo `ProcessoPdf<->PdfSeguro`, padronizar relógio SQL. | 3ª PR | Regressão de fronteira transacional ou concorrência no login. | Mesmas suítes HTTP/concorrência verdes; zero regressão em contratos REST. |
| **7ª** | `refactor/flutter-desacoplamento` | **Organização Flutter (`ACP-04`, `REG-02`, `INC-04`, `NOV-03`, `TST-04`)**: remover `AccessPage`, unificar `document_picker.dart`, alinhar regexes com backend e desacoplar navegação de `LoginPage`. | 1ª PR | Regressão de navegação/UX no S10e. | Testes de widget e validação física no S10e aprovados. |

### Proposta da próxima PR corretiva imediata
Recomenda-se abrir **`fix/vul-06-android-saf-sessao`** (prioridade máxima em segurança Android, sem dependência externa) — ou, em paralelo imediato para destravar a `main`, corrigir **`NOV-01` (`test_painel.py`)** que atualmente deixa o workflow `Testes do FairGo Admin` vermelho em `69764dd`.
