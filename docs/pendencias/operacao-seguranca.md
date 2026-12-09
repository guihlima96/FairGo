# Operação e segurança

| ID | Estado | Pendência e resultado esperado | Origem |
|---|---|---|---|
| OS-01 | Validar antes da exposição pública | Revisar cotas de upload por conta, controle de abuso, concorrência e isolamento do conversor de PDFs no ambiente de destino. O processo separado herda as permissões do backend. | [#7](https://github.com/guihlima96/FairGo/pull/7), [#9](https://github.com/guihlima96/FairGo/pull/9), [Backend](../../backend/README.md) |
| OS-02 | Validar antes da exposição pública | Medir legibilidade e tempo de conversão com CNH digital e documentos digitalizados reais de uso autorizado no ambiente de destino. Incluir documentos de várias páginas e avaliar se o limite vigente atende aos casos legítimos. | [#7](https://github.com/guihlima96/FairGo/pull/7), [#9](https://github.com/guihlima96/FairGo/pull/9) |
| OS-03 | Decidir | Definir períodos de retenção e exclusão, acesso aos dados pessoais e atendimento a solicitações. Incluir documentos, versões, histórico e backups na decisão. | [#9](https://github.com/guihlima96/FairGo/pull/9), [Cadastro e segurança](../cadastro-e-seguranca.md) |
| OS-04 | Implementar | Planejar rotação automatizada da chave do cofre com recifragem dos documentos e teste de restauração. | [#3](https://github.com/guihlima96/FairGo/pull/3), [Backend](../../backend/README.md) |
| OS-05 | Avaliar | Avaliar integração com antivírus externo para o fluxo de documentos. | [Backend](../../backend/README.md) |
| OS-06 | Validar antes da exposição pública | Validar o proxy confiável e a prevenção de acesso direto. Calibrar as janelas por par, conta, origem e sistema com redes compartilhadas, IPv6 e carga concorrente. Medir contenção e indisponibilidade se a cota global for esgotada. | [#8](https://github.com/guihlima96/FairGo/pull/8), [Etapa 5](../etapa-5-driver-admin.md) |
| OS-07 | Avaliar | Avaliar ferramenta de migrações versionadas, como Flyway, quando a evolução do esquema justificar. A atualização de restrições que rodava a cada reinício já foi corrigida. | [#7](https://github.com/guihlima96/FairGo/pull/7), revisão do projeto |

REG-001.3 prepara catálogo e consulta temporal em migração manual. Permanecem pendentes o inventário do ambiente instalado, validação normativa e autorização de promoção de SJC, procedimento de sucessão de publicação sem término, e ensaio de baseline Flyway em OS-07.

## Governança e controles correlatos da `AUD-001.0`

Sem duplicar a matriz central de [AUD-001.0](../auditoria/AUD-001.0.md), permanecem vinculados à operação e segurança:

- **Endurecimento de aplicação e CI:** contenção de concorrência em PBKDF2 (`VUL-02`), cotas por origem/titular em `ContatoDriver` e uploads manuais (`VUL-01`, `VUL-04`), CSP sem estilo inline no painel Admin (`VUL-03`), fixação de GitHub Actions por SHA completo (`VUL-05`) e aferição de cobertura compatível com bytecode Java 25 (`GOV-02`, `TST-01`, `TST-02`).
- **Configuração de IDE e higiene do repositório:** remover `.vscode/settings.json` versionado pela PR #41 e artefatos residuais da raiz, expandindo o `.gitignore` em PR corretiva dedicada (`GOV-01`, `INC-06`).
- **Governança de revisões, checks de CI e branches no GitHub:** adotar revisão formal registrada nas PRs (com auditoria independente pelo **Gemini 4 Carbon**, planejamento/revisão técnica pelo **ChatGPT**, implementação pelo **Antigravity** e autorizações/merges pelo **responsável FAIRGO**), padronização estrita em Conventional Commits, limpeza controlada das branches integradas e regras de proteção na `main` que considerem os filtros `paths:` de `driver-flutter.yml` (usando job gate sempre reportado ou exigindo apenas checks universais até a implantação desse gate, evitando travar PRs não aplicáveis — `GOV-04`).

SEC-001.1 / VUL-02: controle PBKDF2 por JVM implementado para revisão. Pendentes calibração com carga representativa e auditoria independente Carbon Security Audit (Gemini 4 Carbon), revisão ChatGPT e aprovação expressa do responsável.

SEC-001.2 / VUL-01: validar em auditoria independente a ordem de aquisição das reservas, proteção de segredos e calibração em ambiente com proxy, múltiplas instâncias e contenção da chave global.

SEC-001.3 / VUL-04: cotas de uploads manuais (20/15min por titular), limite de sessões simultâneas Driver (3 por conta) e contenção Admin por origem (20/5min) implementados na PR #46 prevista (`fix/sec-001-3-uploads-sessoes-admin`). Pendentes validação completa com PostgreSQL/CI, calibração em carga e redes compartilhadas (`OS-06`), auditoria independente e aprovação do responsável.

## MAP-002.0 · Retomada e descarte do mapa Android

**HOM-007.2 — SecurityException (`WAKE_LOCK`).** O stack informado apontava ausência de `WAKE_LOCK` durante `VirtualDisplayController.resetSurface` na retomada da superfície anterior à PR #70. A inspeção do pacote `org.maplibre.android` (`11.11.0`) confirma que o manifesto do SDK não declara `WAKE_LOCK` e `MapView` não referencia `WakeLock`/`PowerManager`; a solicitação ocorreu na camada de plataforma/sistema Android Framework (`VirtualDisplay` / serviços de exibição na ROM Android 10) para o UID do aplicativo. A permissão normal `WAKE_LOCK` permanece declarada no manifesto principal (conferida pelo CI no APK ARM64) e o aplicativo não adquire nenhum wake lock próprio.

**HOM-007.1 — destruição nativa, bloqueadora até homologação física.** O relato cita `libmaplibre.so`, `memcpy`, destrutor de `MapRenderer` e `FinalizerDaemon`. A presença desses frames localiza a falha no encerramento nativo, mas não identifica quem invalidou a memória. `BufferQueue` abandonado e desconexão EGL são evidências de transição da superfície, insuficientes para atribuir causalidade. No SDK 11.11.0, `MapView.onDestroy` delega a destruição ao mapa nativo e ao renderizador; `MapRenderer` também declara um finalizador nativo. O FAIRGO não invoca esse finalizador diretamente. **A aprovação do CI em emulador não encerra `HOM-007.1`, que permanece bloqueadora até re-homologação física no Galaxy S10e.**

### MAP-002.1 — Robustez cartográfica e homologação automatizada (`AUD70-01`–`AUD70-04`)

- **`AUD70-01` (câmera e interrupções):** `MapCameraController` e `DriverMap` separam primeira localização (`moveCamera`, preservando posição manual após `REASON_API_GESTURE` e retomada) de recentralização explícita (`animateCamera` com `CancelableCallback` que retenta se interrompida por pausa/desanexação, sem retentar após gesto ou descarte), validam coordenadas (`[-90, 90]` / `[-180, 180]`) e ignoram callbacks após `dispose()`.
- **`AUD70-02` (gestos e composição):** mantida composição híbrida (`AndroidViewSurface`) com `gestureRecognizers: const {}` sob a premissa documentada de ausência de ancestral scrollável em `DriverCentral` (reavaliar com `EagerGestureRecognizer` caso surjam listas/sheets envolvendo o mapa).
- **`AUD70-03` e `AUD70-04` (robustez de `map_lifecycle.sh`):** remoção prévia de `/sdcard/map-probe.xml` antes de cada `uiautomator dump`, coordenadas de gestos proporcionais à resolução (`wm size`), verificação explícita de `mWakefulness` (`Asleep`/`Awake`) no bloqueio/desbloqueio, restauração do APK alvo ao término e registro de `PID` e `PSS` por ciclo, mantendo a instrumentação documental (`PreviewInstrumentation`) separada.
- **Limitação em emulador:** o ensaio `map_lifecycle.sh` utiliza `map-probe.apk` sintético em emulador x86_64 e não substitui a validação física abaixo.

O stack de retomada contém VirtualDisplayController.resetSurface. O mapa usa composição híbrida explícita de Flutter, mantendo o SurfaceView do MapLibre na hierarquia da Activity. Isso retira o VirtualDisplay desse caminho específico. A integração combina o estado da Activity com o vínculo da View à janela, pausa e para antes de destruir e ignora eventos posteriores ao descarte. MainActivity continua registrando uma fábrica com o Lifecycle da Activity. MapLibre, Java e a política de sessão permanecem nas versões existentes. Avaliar fluidez das sobreposições e gestos no aparelho após a mudança de composição.

**Homologação no S10e (Android 10/ARM64):** anotar versão do APK, PID e PSS inicial com o mapa estabilizado. Repetir dez ciclos de início/segundo plano e bloqueio/desbloqueio, alternar mapa → Minha conta → mapa e mapa → veículos → mapa, repetir logout/login. Conferir estilo carregado, arraste, zoom, localização e recentralização em cada série. Comparar PSS em repouso no início e ao final de séries com a mesma área de mapa; registrar tendência, PID, falhas e fluidez. Coletar stack nativo simbolizado/build ID se o processo encerrar, omitindo coordenadas e dados de contas. O teste do emulador usa dados sintéticos e não encerra a pendência física.

Referência técnica: [composição de Platform Views no Flutter](https://docs.flutter.dev/platform-integration/android/platform-views).

## HOM-008.1 — Investigar encerramento de sessão relatado

Na base f30bf8c o login emite acesso de oito horas. A PR #60 tratou leitura SAF; a #61 tratou a remoção de sessão Android comprovadamente inválida; a #69 centralizou restauração, expiração e HTTP 401 no Flutter. Logout, redefinição de senha e limite por motorista também podem invalidar acesso antes do vencimento. Sem o instante de emissão, expiração, resposta HTTP e sequência de eventos do aparelho, a causa do relato permanece indeterminada. Na re-homologação, registrar horários, retorno do segundo plano e códigos HTTP com conta sintética, sem coletar tokens. A SEC-002.0 entrega o núcleo backend optativo. A integração Android, a homologação física e a auditoria Gemini 4 Carbon permanecem pendentes.

## SEC-002.0.1 — Pendências antes da ativação pública do protocolo rotativo

- **AUD71-02 (crescimento do histórico e expurgo):** implementado na PR #74 (`SEC-002.0.2`) com `ExpurgoSessoesDriver` em lotes configuráveis (`lote=200`, `intervalo-segundos=300`, bloqueio prévio em `contas_driver FOR UPDATE SKIP LOCKED` e revalidação sob lock), índices específicos, preservação de `atual=false` em famílias ativas e métricas JMX `br.fairgo:type=ExpurgoSessoesDriver`. Ativação automática mantida desativada por padrão (`fairgo.sessao.expurgo.habilitado=false`) até aprovação da política de expurgo, calibração em carga (incluindo crescimento residual de famílias continuamente renovadas) e aprovação do procedimento de revogação após restauração de backup.
- **AUD71-04 (contenção e calibração de cotas):** calibrar as cotas de renovação (`120/15min` por origem e `6.000/15min` global) considerando proxy confiável, redes compartilhadas (NAT/IPv6) e contenção da chave global (`OS-06`).
- **AUD71-05 (filtro de autenticação e consistência temporal):** auditar o filtro `SegurancaDriver` quanto ao uso misto de `now()` vs `clock_timestamp()` e consistência temporal entre leitura de sessão legada e renovação rotativa (`INC-05`).
