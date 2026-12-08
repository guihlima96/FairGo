# Pendências do FairGo

Índice atualizado em 01/12/2026 até a integração da PR #41 em `0b8465c`. Use os IDs para referenciar os itens em futuras PRs. Ao concluir um item, registre o resultado e o link da PR ou da decisão. A [especificação mestre](../../FAIRGO_SPEC.md) é a referência para regras aprovadas.

| Área | Registro |
|---|---|
| Driver e Admin | [Cadastro, autenticação e análise de documentos](driver-admin.md) |
| Operação e segurança | [Exposição pública, manutenção e privacidade](operacao-seguranca.md) |
| Produto e arquitetura | [Decisões para corridas, tarifas e evolução dos módulos](produto-arquitetura.md) |
| Auditoria e planejamento corretivo | [Consolidação AUD-001.0 e matriz de rastreabilidade](../auditoria/README.md) |

## Estado das PRs revisadas (#1 a #41)

| PRs | Situação após a integração da PR #41 (`0b8465c`) |
|---|---|
| [#1](https://github.com/guihlima96/FairGo/pull/1) e [#2](https://github.com/guihlima96/FairGo/pull/2) | Integradas. A validação do backend iniciada na #2 foi coberta pelas suítes das PRs posteriores. Higiene residual da raiz registrada em `INC-06`. |
| [#3](https://github.com/guihlima96/FairGo/pull/3), [#4](https://github.com/guihlima96/FairGo/pull/4) e [#5](https://github.com/guihlima96/FairGo/pull/5) | Integradas. Conferência manual, histórico, CI e fila do Admin entregues. Endurecimento de CSP e pinagem de Actions planejados em `VUL-03` e `VUL-05`. |
| [#6](https://github.com/guihlima96/FairGo/pull/6), [#7](https://github.com/guihlima96/FairGo/pull/7) e [#8](https://github.com/guihlima96/FairGo/pull/8) | Integradas. Planejamento do Driver, conferência manual com PDF, autocadastro, login e parte da recuperação entregues. Contenção de concorrência PBKDF2 e unicidade de celular acompanhadas em `VUL-02` e `VUL-07`. |
| [#9](https://github.com/guihlima96/FairGo/pull/9), [#10](https://github.com/guihlima96/FairGo/pull/10) e [#11](https://github.com/guihlima96/FairGo/pull/11) | Integradas. Veículos e documentos do Driver na fila Admin, registro de pendências e consulta de pré-elegibilidade entregues. Cotas manuais de upload e escolha futura de veículo seguem em `VUL-04`, `OS-01` e `PA-08`. |
| [#12](https://github.com/guihlima96/FairGo/pull/12) e [#13](https://github.com/guihlima96/FairGo/pull/13) | Integradas. Diagnóstico arquitetural (`ARQ-800`) e extração de `ResultadoCadastro` e `Placa` (`ARQ-801`). |
| [#14](https://github.com/guihlima96/FairGo/pull/14), [#15](https://github.com/guihlima96/FairGo/pull/15) e [#16](https://github.com/guihlima96/FairGo/pull/16) | Integradas. Desafios de contato, conferência visual auditada e planejamento de provedores. Cotas por origem em `ContatoDriver` e alinhamento de aprovação com `identidade_motorista_atual` constam em `VUL-01`, `INC-01` e `DA-02`. |
| [#17](https://github.com/guihlima96/FairGo/pull/17) e [#18](https://github.com/guihlima96/FairGo/pull/18) | Integradas. Emissão interna e consumo de token de recuperação com revogação de sessões, reservas compostas de login e métricas JMX. Precedência de `ObservacaoLogin` e calibração seguem em `REG-04` e `OS-06`. |
| [#19](https://github.com/guihlima96/FairGo/pull/19) e [#20](https://github.com/guihlima96/FairGo/pull/20) | Integradas. Processamento e cifra documental isolados (`ARQ-802`) e catálogo diagnóstico `ARQ-803.0`. A proposta C (`ARQ-803.3`) permanece pendente (`GOV-05`). |
| [#21](https://github.com/guihlima96/FairGo/pull/21), [#22](https://github.com/guihlima96/FairGo/pull/22) e [#23](https://github.com/guihlima96/FairGo/pull/23) | Integradas. Fila administrativa por prontidão, motivos públicos de rejeição e isolamento criptográfico de `ProvaCodigo` (`ARQ-803.1`). Ajuste do guia Admin registrado em `REG-03`. |
| [#24](https://github.com/guihlima96/FairGo/pull/24) e [#25](https://github.com/guihlima96/FairGo/pull/25) | Integradas. Fundação Flutter/Android (ARM64, API 29) e login com sessão cifrada via `AndroidKeyStore`. Auto-recuperação do arquivo de sessão e cobertura de `SessionStore` constam em `VUL-06` e `TST-04`. |
| [#26](https://github.com/guihlima96/FairGo/pull/26) e [#27](https://github.com/guihlima96/FairGo/pull/27) | Integradas. Infraestrutura modular de notificações com Brevo em homologação (`INT-001.1`) e matriz regulatória de São José dos Campos (`REG-001.0`). Tratamento de `Resultado.RECUSADO` e testes de configuração constam em `REG-01` e `TST-03`. |
| [#28](https://github.com/guihlima96/FairGo/pull/28), [#29](https://github.com/guihlima96/FairGo/pull/29), [#30](https://github.com/guihlima96/FairGo/pull/30) e [#31](https://github.com/guihlima96/FairGo/pull/31) | Integradas. Autocadastro em quatro etapas, verificação de e-mail e recuperação no app, edição intermediária de CPF, visibilidade individual e bloqueio de espaços em novas senhas. Limpeza de código morto e paridade de validações em `REG-02`, `REG-05` e `INC-04`. |
| [#32](https://github.com/guihlima96/FairGo/pull/32) | Integrada. Normalização compartilhada de e-mail no cadastro (`ARQ-803.2`) e estudo conceitual de identidade multi-aplicativo. |
| [#33](https://github.com/guihlima96/FairGo/pull/33), [#34](https://github.com/guihlima96/FairGo/pull/34), [#35](https://github.com/guihlima96/FairGo/pull/35) e [#36](https://github.com/guihlima96/FairGo/pull/36) | Integradas. Diagnóstico `REG-001.1`, extração de `ElegibilidadeVeicular` (`REG-001.2`), catálogo municipal e políticas com vigência (`REG-001.3`) e ensaio concorrente determinístico após deadlock (`REG-001.3.1`). |
| [#37](https://github.com/guihlima96/FairGo/pull/37) e [#39](https://github.com/guihlima96/FairGo/pull/39) | Integradas. Gerenciamento veicular no Flutter e Design System `UI-001.1` com `VehicleCard`. Modularização de telas/navegação planejada em `ACP-04`. |
| [#38](https://github.com/guihlima96/FairGo/pull/38) e [#40](https://github.com/guihlima96/FairGo/pull/40) | Integradas. Protótipo interno de extração posicionada de CRLV-e (`DOC-001.1`) e fluxo assistido em homologação sintética (`DOC-001.2`). Desacoplamento de `ProcessoPdf`, eliminação da reextração duplicada e ciclo SAF Android planejados em `ACP-03`, `ACP-05`, `DUP-02`, `DUP-03` e `VUL-06`. |
| [#41](https://github.com/guihlima96/FairGo/pull/41) | Integrada. Runtime do backend atualizado para Java 25 (`0b8465c`). Correção histórica documental consolidada na `AUD-001.0`; remoção de `.vscode/settings.json` e compatibilidade de ferramentas de teste acompanhadas em `GOV-01` e `GOV-02`. |

As revisões anteriores trataram a conversão de PDF antes da transação, os arquivos temporários do conversor, as revisões auditadas, o formato de `/me` e a repetição da suíte Driver. A auditoria técnica acumulada até a PR #41 e os oito grupos de trabalho corretivo estão consolidados em [AUD-001.0](../auditoria/AUD-001.0.md).

## Evidências de CI, homologação física e bloqueios públicos (base `0b8465c`)

| Tipo de evidência | Situação |
|---|---|
| CI na `main` após #41 | [Backend/Admin em Java 25](https://github.com/guihlima96/FairGo/actions/runs/46622796479) aprovado em `0b8465c`; [Flutter/Android](https://github.com/guihlima96/FairGo/actions/runs/46618332420) aprovado na base funcional `4995a4c`. |
| Galaxy S10e e ensaios sintéticos | PRs #30 e #31 com homologação física concluída (**19/19** na #31). PR #37 com **29/30** aprovados após a #39 (expiração/revogação efetiva de sessão pendente). PR #38 com testes sintéticos aprovados e documentos reais não homologados. PR #39 com **30/30** testes físicos aprovados. PR #40 com homologação física **aprovada no Samsung Galaxy S10e** com PDFs sintéticos (registro integrado pela PR #53; vedado o uso de documentos pessoais reais). |
| Exposição pública | SMS desativado (`INT-001.2`) e e-mail restrito à lista de homologação. Permanecem bloqueadores os itens marcados como impedimento público na [matriz AUD-001.0](../auditoria/AUD-001.0.md#31-índice-rápido-dos-37-achados), revisão da política de senha e MFA, contingência para perda de contato, cotas e operação (`OS-01`–`OS-06`), autenticidade oficial (`DA-05`) e validações da [frente Compliance](../compliance/README.md). |

## Atualização `ARQ-803.0.1` — base `69764dd` (PRs #43 a #57)

- **Entregas integradas:** consolidação da auditoria (`#43`), endurecimento backend `SEC-001.1`–`SEC-001.3` (`#44`–`#46`), extração CSS no painel Admin (`#47`), central offline + localização + documentos/CRLV manual no Driver (`#48`–`#51`), evolução cartográfica até a adoção definitiva do **MapLibre Native** (`#52`–`#55`), preservação de conferências documentais (`#56`) e calendário pt-BR (`#57`).
- **Estado do CI em `69764dd`:** `FairGo Driver Flutter` aprovado (`47687599822`); `Testes do FairGo Admin` reprovado (`47687599805`) por `ReadTimeoutError` no Selenium em `test_painel.py` (`NOV-01`). Causa: Chrome headless no runner Linux sem `--disable-dev-shm-usage` (travamento do renderer em `navegador.get`) aliado a esperas acopladas ao `setInterval` de 15 s e ausência de sincronização explícita pós-`consultar()`/`visor` (`TST-05`).
- **Reavaliação e roadmap:** ver [ARQ-803.0.1](../arq-803-0-1-reavaliacao.md) para a matriz atualizada dos 37 achados + 3 novos (`NOV-01`–`NOV-03`), catálogo de reutilização e sequência de pequenas PRs corretivas (próxima recomendada: `fix/vul-06-android-saf-sessao`, além da estabilização imediata de `NOV-01`).

## Homologação física pós-`1f773e4` — `HOM-006.1` (`DOC-002.4`)

- **PRs #62 (`UI-004.0`), #63 (`UI-004.1`) e #64 (`UI-004.2`):** homologadas fisicamente no Samsung Galaxy S10e pelo responsável (incluindo 9/9 na #63 e 11/11 na #64 em 07/12/2026).
- **`HOM-006.1` (Bloqueadora, PR #65 / `DOC-002.3`):** encerramento inesperado (`IllegalArgumentException: Service not registered` em `PreviewChannel$Job.finish`) reproduzido duas vezes em 07/12/2026 no Galaxy S10e (Android API 29) ao pré-visualizar CNH em PDF, devido ao sombreamento de `context` entre `Activity` (`bindService`) e `ApplicationContext` (`unbindService`). Correção e suíte de regressão no `PreviewChannel` real implementadas em `DOC-002.4` ([detalhes em Driver e Admin](driver-admin.md#hom-0061--ciclo-de-vida-da-pré-visualização-documental-doc-0024)); **correção validada fisicamente no Galaxy S10e em 07/12/2026**.
- **`AUD71-06` (`DOC-002.5` — parcialmente mitigado):** `OutOfMemoryError` (`8388672` bytes com `growth limit 16777216` / `16 MiB`) na execução CI `48118442043` da instrumentação Android API 29 (`MAX_BYTES + 1`). Mitigado com liberação antecipada de `Job.data` e do payload local em `PreviewChannel.render()` antes de `binder.transact`, codificação direta em `ByteBuffer` na instrumentação e comprovação de PDF RC4-128 criptografado (`SecurityException`); entretanto, o emulador atual reporta `maxMemory = 512 MiB` (sem reproduzir o limite de `16 MiB`) e `StandardMethodCodec.decodeMethodCall` ainda aloca cópia `byte[]` na decodificação ([detalhes em Driver e Admin](driver-admin.md#hom-0061--ciclo-de-vida-da-pré-visualização-documental-doc-0024)). **Conclusão dependente de revisão técnica e homologação física no Galaxy S10e.**

## UI-004.3 · Meus veículos

Em 07/12/2026, no Samsung Galaxy S10e (Android API 29), o responsável aprovou os 24/24 testes físicos da PR #65 sem ressalvas e validou o HOM-006.1 após a correção da PR #66. Durante a autorização administrativa de reenvio de documentos, revalidou também a preservação das caixas de conferência documental da PR #56. Estes resultados registram homologação física dos cenários avaliados; a auditoria independente de segurança é uma atividade separada.
