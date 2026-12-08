# ARQ-803.0.1 — Reavaliação Arquitetural e Planejamento Incremental

**Base analisada:** `main`, commit `69764dd` (pós-PR #57).  
**Escopo:** entrega exclusivamente documental, sem refatorações de código, alterações de API, esquema PostgreSQL, dependências ou workflows.

---

## 1. Verificação da base, homologações físicas e workflows pós-PR #57

- **Commit na `main`:** `69764dd` (`UI-003.0 — Datas e calendário do Driver em português brasileiro (#57)`).
- **Workflow `FairGo Driver Flutter` (run `47687599822`):** **aprovado** em `69764dd`.
- **Workflow `Testes do FairGo Admin` (run `47687599805`):** **reprovado** em `69764dd` durante `test_painel.py` (`Ran 2 tests in 398.926s, FAILED (errors=1)` com `urllib3.exceptions.ReadTimeoutError: Read timed out (read timeout=120)` no WebDriver). Os runs anteriores pós-PR #56 (`47669181729`) e pós-PR #55 (`47396018495`) haviam sido aprovados, caracterizando falha intermitente/sensível a sincronização (`NOV-01`).
- **Homologação física no Samsung Galaxy S10e:** conforme registro integrado pela **PR #53** (`ddda5e1` em [driver-admin.md](pendencias/driver-admin.md)), a **PR #40 (`DOC-001.2`) teve homologação física aprovada no Samsung Galaxy S10e**, confirmada pelo responsável com PDFs sintéticos (vedado o uso de documentos pessoais reais).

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
O backend permanece um **monólito modular** em Java 25, Spring Boot `3.5.7`, `JdbcTemplate` e PostgreSQL, concentrando **35 classes** no pacote raiz `br.fairgo` (contra 14 nos subpacotes `documentos`, `notificacoes`, `seguranca` e `veiculos`).

| Componente | Acoplamento observado | Impacto arquitetural |
|---|---|---|
| `ContaDriver` | Mistura controlador REST, parsing/validação HTTP, SQL de `usuarios`/`contas_driver`/`sessoes_driver`, derivação PBKDF2 e reserva/devolução de cotas. | Impede extração de `ARQ-803.3` e dificulta testes unitários sem banco (`TST-01`, `ACP-01`). |
| `CadastroVeiculoDriver` | Injeta `CadastroCompartilhado`, `JdbcTemplate` direto e `AnaliseCrlvDriver` (para ler `X-FairGo-Crlv-Assistido`). | Acoplamento controlador-a-controlador (`ACP-03`) e mistura de camada HTTP com SQL. |
| `AnaliseCrlvDriver` | Concentra endpoint HTTP, chave HMAC efêmera, leitura multipart, regra CRLV e `JdbcTemplate` direto. | Impede reuso limpo da análise e força reextração na confirmação (`DUP-03`). |
| `ProcessoPdf` e `PdfSeguro` | `ProcessoPdf` (superclasse abstrata) referencia `PdfSeguro.Ocupado`, `PdfSeguro.SaidaExcedida` e `PdfSeguro.class` (`ACP-05`), e `PdfSeguro`/`TextoPdf` duplicam validação (`DUP-02`). | Ciclo entre classe base e subclasse em `br.fairgo.documentos`. |

### 2.2 Cliente Flutter e camada nativa Android (`apps/driver/`)
O cliente mantém **Flutter 3.50.1 / Dart 3.14.0** e **Java 17 / Android API 29** no build Android.

| Componente | Organização e acoplamento observado | Impacto arquitetural |
|---|---|---|
| `DriverApi` (`lib/core/driver_api.dart`, 13,7 KB) | Classe única com transporte `dart:io`, construção manual de `multipart/form-data`, mapeamento de erros HTTP e DTOs inline (`crlvAssisted` mutável). | Dificulta evolução para Passenger/Recharge e testes isolados (`ACP-04`). |
| `LoginPage` (`login_page.dart`, 10,3 KB) | Gerencia sessão, timer de expiração, `WidgetsBindingObserver` e navegação condicional por flags booleanas (`viewingProfile`, `viewingVehicles`, `viewingDocuments`). | Acopla estado de sessão à árvore de telas (`ACP-04`). |
| `VehiclesPage` (`vehicles_page.dart`, 19,2 KB) | Controla 3 sub-visões (`list`, `create`, `detail`), 4 controllers, estado CRLV assistido/manual e chama `MethodChannel('br.fairgo.driver/pdf')` diretamente. | Maior componente do app; duplica canal de seleção documental (`NOV-03`). |
| `DocumentsPage` (`documents_page.dart`, 10,0 KB) | Usa `document_picker.dart` e `DriverDate`/`DriverDatePicker`, mantendo estado e reconciliação de falhas na tela. | Padrão monolítico por página, menor risco imediato. |
| `MainActivity.java` (194 linhas) | Acumula `ForegroundLocation`, câmera, leitura SAF em `new Thread(...)` sem timeout (`VUL-06`), sessão AES-GCM sem auto-recuperação (`VUL-06`) e registro de `DriverMap`. | Ponto único de fragilidade de segurança e ciclo de vida Android. |

### 2.3 Avaliação de testes de arquitetura (ArchUnit / Java 25)
A adoção futura de **ArchUnit** (ou verificador equivalente de fronteiras entre `br.fairgo` e subpacotes reutilizáveis) exige validação prévia de compatibilidade com **bytecode Java 25 (classfile version 69)** no runner Temurin 25 do CI, conforme `GOV-02` e [docs/arquitetura.md](arquitetura.md#compatibilidade-de-futuras-ferramentas-de-testes-com-java-25). Recomenda-se validar a versão compatível com ASM/classfile 69 em PR dedicada após a extração `ARQ-803.3`–`803.5`, evitando falhas de instrumentação em build.

---

## 3. Adoção definitiva do MapLibre Native (`MAP-001.2`) e fronteiras

A PR #55 (`06fa429`) consolidou o **MapLibre Native Android SDK (`11.11.0`)** via `PlatformView` (`AndroidView` + `MethodChannel`), removendo o Leaflet e preservando **JDK 17** no build Android.

- **Flutter (`DriverMap`):** layout, `LocationPanel`, botão de recentralização, overlay de erro e consumo do `MethodChannel` (`showFix`, `styleFailed`, `retryStyle`).
- **Camada nativa Android (`DriverMap.java`, `MapSurfaceLifecycle.java`, `CartografiaDriver.java`):** ciclo de vida desacoplado da `Activity`, `ComponentCallbacks` de memória, câmera, `GeoJsonSource`/`CircleLayer` e URI de estilo (`CartografiaDriver.ESTILO`).
- **Pendência cartográfica (`NOV-02`):** `CartografiaDriver.ESTILO` fixa `https://tiles.openfreemap.org/styles/liberty` (sem SLA); antes da operação comercial, parametrizar por ambiente apontando para **Protomaps (PMTiles)** ou **Martin** próprios.

---

## 4. Preparativos para tempo real, roteamento, disponibilidade e despacho

Sem implementar OSRM, PostGIS ou WebSocket nesta etapa, o monólito modular deve observar quatro fronteiras futuras:
1. **Localização em tempo real:** serviço em primeiro plano explícito com consentimento e canal dedicado (WebSocket autenticado ou telemetria REST em janela curta), sem histórico bruto contínuo fora da finalidade.
2. **Roteamento e distância (OSRM):** **OSRM (BSD-2-Clause, MLD)** sempre atrás do backend Java/Spring Boot, fornecendo distância/tempo/polilinha para tarifas, cancelamentos e `LineLayer` no MapLibre.
3. **Disponibilidade e despacho:** separar estado cadastral (`aprovado`) de estado operacional e escolha de veículo (`PA-08`), com reserva transacional no PostgreSQL contra duplo aceite.
4. **Geoespacial:** avaliar **PostGIS** somente se consultas espaciais por raio/região superarem indexação simples por bounding box / geohash.

---

## 5. Identidade universal e migrações versionadas

- **Identidade universal ([`identidade-conceitual.md`](identidade-conceitual.md)):** separar `PESSOA`, `CONTA_CONSUMIDOR` e `PERFIL` antes de iniciar `Passenger` ou `Recharge`, preservando UUIDs públicos e o AAD do `Cofre`. Depende de `INC-03` e decisão sobre `VUL-07`.
- **Migrações versionadas (`OS-07`):** realizar ensaio formal de **baseline Flyway** em cópia restaurada para unificar `spring.sql.init` e `backend/migrations/reg-001-3.sql`, mantendo `SPRING_SQL_INIT_MODE=never` em produção.

---

## 6. Matriz Individual de Reavaliação dos Achados (`AUD-001.0` + Novos)

### 6.1 Resumo quantitativo reconciliado (base `69764dd`)

| Categoria | Quantidade | Identificadores |
|---|---:|---|
| **Resolvido integralmente (`AUD-001.0`)** | **1** | `GOV-03` |
| **Resolvido em código — pendente calibração/auditoria (`AUD-001.0`)** | **3** | `VUL-01`, `VUL-02`, `VUL-04` |
| **Parcialmente resolvido (`AUD-001.0`)** | **5** | `VUL-03`, `DUP-04`, `GOV-01`, `GOV-02`, `GOV-05` |
| **Vigente / Pendente (`AUD-001.0`)** | **28** | `VUL-05`–`07`, `REG-01`–`05`, `INC-01`–`06`, `DUP-01`–`03`, `ACP-01`–`05`, `TST-01`–`05`, `GOV-04` |
| **Subtotal `AUD-001.0`** | **37** | Todos os 37 achados originais reconciliados |
| **Novos achados pós-PR #43 (Vigentes)** | **3** | `NOV-01`, `NOV-02`, `NOV-03` |
| **Total geral da matriz** | **40** | `37` + `3` |

### 6.2 Matriz individual completa (40 achados)

| ID | Estado em `69764dd` | Evidência objetiva | Prioridade | Dependências | Encaminhamento |
|---|---|---|---|---|---|
| `VUL-01` | Resolvido em código *(calibração/auditoria pendentes)* | PR #45 (`6e0c7f3`): `TentativasContato` e `ErrosEntradaDriver` em `ContatoDriver`. | Baixa *(operação)* | `OS-06` | Calibrar cotas em homologação e concluir auditoria. |
| `VUL-02` | Resolvido em código *(calibração/auditoria pendentes)* | PR #44 (`e8e7913`): `DerivacaoLimitada` em `SegurancaDriver`. | Baixa *(operação)* | Carga em homologação | Medir taxa de 429/latência e concluir auditoria. |
| `VUL-03` | Parcialmente resolvido | PR #47 (`a0660d4`) extraiu `painel.css`; sem headers CSP/`Referrer-Policy` no backend. | Alta | `NOV-01` (CI Admin) | PR `fix/vul-03-csp-admin` adicionando CSP e `Referrer-Policy`. |
| `VUL-04` | Resolvido em código *(calibração/auditoria pendentes)* | PR #46 (`7c6b6eb`): `TentativasUpload`, `LimiteSessoes` e `TentativasAdmin`. | Baixa *(operação)* | `OS-06` | Calibrar em carga/NAT e concluir auditoria. |
| `VUL-05` | Vigente | `.github/workflows/*.yml` usam `@v4` e `@v2` em vez de SHA-40. | Média | Nenhuma | PR `chore/ci-sha-higiene` fixando SHAs completos. |
| `VUL-06` | Vigente | `MainActivity.java:78` (`new Thread` sem timeout) e `:190` (sem limpeza de `driver-session`). | **Máxima** | Nenhuma | PR `fix/vul-06-android-saf-sessao` (prioridade imediata). |
| `VUL-07` | Vigente *(aguarda decisão)* | `driver.sql` mantém `celular` sem `UNIQUE` em `contas_driver`. | Média | Decisão de produto / `INC-03` | Definir regra e migrar com tratamento de duplicados. |
| `REG-01` | Vigente | `ContatoDriver`/`EntregaDriver`: falha no envio consome cota/60s e trava recuperação 10 min. | Alta | `INT-001.1` / `DA-03` | Tratar resultado indeterminado/falha sem bloquear conta legítima. |
| `REG-02` | Vigente | `AccessPage` (`access_page.dart`) permanece no projeto sem uso. | Baixa | Nenhuma | Remover em `refactor/flutter-desacoplamento`. |
| `REG-03` | Vigente | `backend/README.md` ainda cita instrução legada no painel. | Baixa | Nenhuma | Atualizar instrução em PR documental/higiene. |
| `REG-04` | Vigente | `ObservacaoLogin` sem verificação HTTP automatizada das métricas e precedência de filtro. | Média | `TST-01` | Validar ordem do filtro e testar métricas via HTTP/JMX. |
| `REG-05` | Vigente | `DriverApi.cadastrar` mascara erros `5xx` explícitos como falha incerta/formato. | Média | Nenhuma | Distinguir `5xx` de erro de formato/rede no `DriverApi`. |
| `INC-01` | Vigente *(aguarda decisão)* | `ValidacaoAdmin.decidir` aceita `identidadeConferida` sem checar `identidade_motorista_atual`. | **Alta** | Decisão de corte `DA-02` | PR `fix/inc-01-02-03-integridade-cadastral`. |
| `INC-02` | Vigente | Coluna `contas_driver.nome_verificado` sem uso pelos leitores `/me` e `/me/situacao`. | Média | `INC-01` | Depreciar/alinhar na mesma frente de integridade cadastral. |
| `INC-03` | Vigente | `POST /api/admin/usuarios` cria `MOTORISTA` sem linha em `contas_driver`. | Alta | `INC-01` / `identidade` | Bloquear ou criar conta vinculada/distinguir na fila Admin. |
| `INC-04` | Vigente | Divergências de regex DDD/e-mail/nome e fuso anual entre Flutter e Backend. | Média | Nenhuma | Alinhar validações em `refactor/flutter-desacoplamento`. |
| `INC-05` | Vigente | Uso misto de `now()`, `CURRENT_TIMESTAMP` e `clock_timestamp()` no SQL. | Média | Nenhuma | Padronizar relógios SQL por semântica transacional. |
| `INC-06` | Vigente | `.vscode/settings.json`, `aboutme`, `fairgo-regras-aprovadas.patch` na raiz; `paths:` parcial em `driver-flutter.yml`. | Baixa | Nenhuma | PR `chore/ci-sha-higiene`. |
| `DUP-01` | Vigente | Filtros Bearer duplicados em `Seguranca.java` e `SegurancaDriver.java`. | Média | `ARQ-803.3` | Extrair extração comum de Bearer preservando políticas distintas. |
| `DUP-02` | Vigente | Validação estrutural PDF repetida entre `PdfSeguro` e `TextoPdf`. | Média | `ARQ-803.4` | Unificar validação estrutural em `ARQ-803.4`. |
| `DUP-03` | Vigente | `AnaliseCrlvDriver.confirmar` reextrai PDF em segundo subprocesso JVM. | Média | `ARQ-803.5` | Reusar resultado assinado ou consolidar fluxo em `ARQ-803.5`. |
| `DUP-04` | Parcialmente resolvido | `EmailCadastro` (PR #32) e `Cabecalho` consolidados; validadores UUID ainda repetidos. | Baixa | Nenhuma | Padronizar parser UUID em utilitário pequeno. |
| `ACP-01` | Vigente | 35 classes no pacote raiz `br.fairgo` com SQL/transação em `@RestController`. | Alta | `ARQ-803.3`–`803.5` | Modularizar em subpacotes após extrações `ARQ-803`. |
| `ACP-02` | Vigente | `CadastroCompartilhado.Alvo` expõe nomes físicos de tabelas e colunas. | Média | `ACP-01` | Encapsular mapeamento em repositório interno. |
| `ACP-03` | Vigente | `CadastroVeiculoDriver` injeta diretamente o controlador `AnaliseCrlvDriver`. | Média | `ARQ-803.5` | Extrair estado/serviço de disponibilidade para `ARQ-803.5`. |
| `ACP-04` | Parcial em ARQ-FLT-001.1 (navegação e sessão extraídas de LoginPage; DriverApi e VehiclesPage pendentes) | `DriverApi`, `LoginPage` e `VehiclesPage` concentram HTTP, flags de rota e UI. | Média | `VUL-06` | Refatorar em `refactor/flutter-desacoplamento`. |
| `ACP-05` | Vigente | Dependência circular `ProcessoPdf <-> PdfSeguro` em `br.fairgo.documentos`. | Média | `ARQ-803.4` | Mover exceções/contrato para `ProcessoPdf` em `ARQ-803.4`. |
| `TST-01` | Vigente | Sem testes `MockMvc`/Spring Security no Maven; skips sem `PGDATABASE=*_test`. | Alta | `GOV-02` | Adicionar suíte `MockMvc` compatível com Java 25. |
| `TST-02` | Vigente | Sem aferição de cobertura (JaCoCo / `flutter test --coverage`) no CI. | Média | `GOV-02` | Avaliar JaCoCo compatível com classfile 69 e cobertura Flutter. |
| `TST-03` | Vigente | Ramos críticos do backend sem cobertura unitária/integrada direta. | Média | `TST-01` | Cobrir ramos de erro e concorrência junto às PRs corretivas. |
| `TST-04` | Parcial em ARQ-FLT-001.1 (ciclo de vida da sessão; demais lacunas pendentes) | Lacunas em `SessionStore`, `DriverApi.perfil`, `LoginPage` e `VehiclesPage`. | Média | `VUL-06`, `ACP-04` | Ampliar testes unitários/widget no Flutter. |
| `TST-05` | Vigente | Esperas acopladas a `setInterval` de 15s e cenários faltantes em `test_painel.py`. | **Alta** | `NOV-01` | Corrigir sincronização determinística em `fix/nov-01-ci-admin-selenium`. |
| `GOV-01` | Parcialmente resolvido | Frase histórica corrigida na PR #43; resta `.vscode/settings.json` versionado. | Baixa | `INC-06` | Remover em `chore/ci-sha-higiene`. |
| `GOV-02` | Parcialmente resolvido | Coexistência JDK 25 / JDK 17 documentada; falta validação de ferramentas Java 25. | Média | `TST-01`, `TST-02` | Validar ArchUnit/JaCoCo/Mockito em runner Temurin 25. |
| `GOV-03` | **Resolvido** | Índice `docs/pendencias/README.md` atualizado na PR #43 e mantido até #57. | — | Concluído | — |
| `GOV-04` | Vigente *(aguarda decisão)* | Sem branch protection formal na `main` e branches remotas órfãs. | Baixa | Decisão do responsável | Configurar proteção considerando `paths:` do CI Flutter. |
| `GOV-05` | Parcialmente resolvido | `ARQ-803.3` documentada e especificada; implementação pendente. | Média | `ARQ-803.3` | Implementar em PR dedicada `ARQ-803.3`. |
| `NOV-01` | **Vigente (Novo)** | `Testes do FairGo Admin` falhou pós-PR #57 (`47687599805`) por `ReadTimeoutError` (120s) no Selenium. | **Máxima** | Nenhuma | Investigar causa raiz no `test_painel.py`/ChromeDriver sem aumentar timeout cegamente. |
| `NOV-02` | **Vigente (Novo)** | `CartografiaDriver.ESTILO` fixo em `tiles.openfreemap.org`; `MainActivity.java` concentra múltiplos serviços. | Média | `VUL-06` | Parametrizar estilo por ambiente e extrair handlers de `MainActivity`. |
| `NOV-03` | **Vigente (Novo)** | `VehiclesPage` chama `MethodChannel('br.fairgo.driver/pdf')` direto (linha 99) em vez de `document_picker.dart`. | Baixa | `ACP-04` | Unificar via `document_picker.dart` em `refactor/flutter-desacoplamento`. |

---

## 7. Catálogo atualizado de componentes reutilizáveis

| Componente / Pacote | Papel reutilizável (Passenger / Recharge) | Política específica mantida isolada |
|---|---|---|
| `br.fairgo.documentos` | Sanitização em bytes e AES-256-GCM com AAD fornecido pelo chamador. | `Cofre` mantém tipos de mobilidade e AAD histórico. |
| `br.fairgo.seguranca` (`ProvaCodigo`, `DerivacaoLimitada`) | Prova HMAC-SHA256 de códigos e controle de paralelismo PBKDF2 por JVM. | Prazo, tentativas e canais pertencem aos fluxos consumidores. |
| `ControleTentativas` | Janelas fixas atômicas no PostgreSQL (`limites_driver`) com devolução controlada. | `TentativasDriver`, `TentativasContato`, `TentativasUpload`, `TentativasAdmin` definem cotas próprias. |
| `LimiteSessoes` | Corte determinístico de sessões excedentes (`expira_em DESC, digest DESC`) sob lock. | Validade (8 h) e vínculo de perfil pertencem ao consumidor. |
| `br.fairgo.notificacoes` | Contratos de entrega desacoplados por canal (`EmailAdapter`, `SmsAdapter`). | `EntregaDriver` e allowlist `EmailHomologacao` pertencem ao Driver. |
| `EmailCadastro.normalizar` / `ElegibilidadeVeicular` / `TokenOpaco` | Normalização canônica, regra pura de elegibilidade e tokens opacos SHA-256. | Persistência, prefixos e parâmetros municipais ficam nos serviços. |
| Flutter `shared/` (`SensitiveField`, `InputMask`, `DriverDatePicker`) e `MapSurfaceLifecycle` | Máscaras, seletor pt-BR, campo sensível e ciclo de vida seguro de `MapView` nativo. | `DriverApi`, rotas, `CartografiaDriver.ESTILO` e telas pertencem ao Driver. |

---

## 8. Roadmap incremental em pequenas PRs independentes

| Ordem | PR prevista | Foco e achados cobertos | Dependências | Risco principal | Critérios de aceite objetivos |
|---:|---|---|---|---|---|
| **1ª** | `fix/nov-01-ci-admin-selenium` | **Estabilização do CI Admin (`NOV-01`, `TST-05`)**: investigar causa raiz do `ReadTimeoutError` na execução `47687599805` e eliminar esperas acopladas a `15s`, sem aumento indiscriminado de timeout. | Nenhuma | Flakiness mascarada em vez de corrigida | `test_painel.py` determinístico e `Testes do FairGo Admin` verde em rodadas consecutivas. |
| **2ª** | `fix/vul-06-android-saf-sessao` | **Segurança Android (`VUL-06`)**: timeout e lifecycle seguro na leitura SAF + auto-recuperação de `driver-session` corrompido em `MainActivity.java`. | Nenhuma | Quebra de restauração de sessão legítima no S10e | Arquivo truncado/tag inválida é removido retornando `null`; leitura SAF lenta expira sem travar UI; CI Flutter verde. |
| **3ª** | `fix/inc-01-02-03-integridade-cadastral` | **Integridade cadastral (`INC-01`, `INC-02`, `INC-03`, `VUL-07` se decidido)**: checar `identidade_motorista_atual` na aprovação, tratar coluna legada e motorista Admin sem `contas_driver`. | Decisão de produto (`DA-02`) | Rejeição inesperada de cadastros legados | Aprovação bloqueada (422) sem parecer `CONFERE`; regressão `test_validacao.py` e `test_driver.py` verde. |
| **4ª** | `fix/vul-03-csp-admin` | **Cabeçalhos CSP Admin (`VUL-03`)**: configurar `Content-Security-Policy` e `Referrer-Policy` no backend para `/admin/**`. | 1ª PR (CI Admin verde) | Bloqueio de imagens JPEG/PDF no `painel.js` | Headers validados em `test_validacao.py` e fluxo visual aprovado em `test_painel.py`. |
| **5ª** | `chore/ci-sha-higiene` | **Higiene e CI (`VUL-05`, `INC-06`, `GOV-01`, `REG-03`)**: fixar actions por SHA-40, completar `paths:` do workflow Flutter, remover `.vscode/settings.json` e residuais da raiz. | Nenhuma | Bloqueio de PRs por filtro de path | Workflows aprovados com SHAs imutáveis; raiz limpa. |
| **6ª** | `refactor/arq-803-3-login` | **Modularização Backend — `ARQ-803.3` (`GOV-05`, `DUP-01`)**: extrair orquestração de login de `ContaDriver` e unificar parsing Bearer sem misturar políticas. | 3ª PR | Regressão transacional/concorrência no login | Preservar 200/401/429, hash fictício, cotas e teste concorrente login vs troca de senha. |
| **7ª** | `refactor/arq-803-4-nucleo-pdf` | **Modularização Backend — `ARQ-803.4` (`ACP-05`, `DUP-02`)**: eliminar ciclo `ProcessoPdf <-> PdfSeguro` e unificar validação estrutural entre `PdfSeguro` e `TextoPdf`. | Nenhuma | Quebra de execução via `PropertiesLauncher` no JAR | `DocumentosTest`, `CrlvDigitalTest` e `test_driver_documentos.py` verdes em classes e JAR. |
| **8ª** | `refactor/arq-803-5-controladores-doc` | **Modularização Backend — `ARQ-803.5` (`ACP-03`, `DUP-03`, `ACP-01`, `ACP-02`, `INC-05`)**: desacoplar `CadastroVeiculoDriver` de `AnaliseCrlvDriver`, evitar reextração redundante e padronizar relógio SQL. | 7ª PR | Regressão de titularidade/bloqueio `FOR UPDATE` | `test_driver_documentos.py` (manual e assistido) verde. |
| **9ª** | `test/backend-archunit-cobertura` | **Qualidade e Testes (`TST-01`, `TST-02`, `TST-03`, `GOV-02`, `REG-04`)**: adicionar `MockMvc`, validar **ArchUnit** (ou equivalente compatível com Java 25/classfile 69) e aferir cobertura. | 6ª–8ª PRs e `GOV-02` | Incompatibilidade de bytecode Java 25 com ASM/JaCoCo | Build Maven `verify` verde em Temurin 25 com regras de fronteira e `MockMvc`. |
| **10ª** | `refactor/flutter-desacoplamento` | **Organização Flutter (`ACP-04`, `REG-02`, `REG-05`, `INC-04`, `NOV-02`, `NOV-03`, `TST-04`)**: remover `AccessPage`, unificar `document_picker.dart`, distinguir `5xx`, alinhar regexes, parametrizar `CartografiaDriver.ESTILO` e ampliar testes. | 2ª PR | Regressão de navegação/UX no S10e | Testes de widget/unitários + validação física no Galaxy S10e aprovados. |
| **11ª** | `fix/reg-01-resiliencia-email` | **Resiliência de Notificações (`REG-01`)**: não consumir cota nem travar recuperação em falha/resultado indeterminado do adaptador de e-mail. | `INT-001.1` / `DA-03` | Reenvio duplicado em resultado indeterminado | Testes de falha de entrega em `VerificacaoContatoTest` e `RecuperacaoDriverTest` verdes. |

### Proposta da próxima PR corretiva imediata
1. **`fix/nov-01-ci-admin-selenium`** — investigar a causa raiz do `ReadTimeoutError` (execução `47687599805`) em `test_painel.py` sem aumento indiscriminado de timeout, restabelecendo o CI Admin na `main`.
2. Em seguida imediata (ou em paralelo independente): **`fix/vul-06-android-saf-sessao`** para eliminar o único achado de gravidade crítica operacional restante na camada nativa Android (`VUL-06`).
