# Driver e Admin

| ID | Estado | Pendência e resultado esperado | Origem |
|---|---|---|---|
| DA-01 | Parcial | Estrutura Flutter, abertura e navegação inicial preparadas na PR #24. Validar no Galaxy S10e. Implementar em etapas futuras o cadastro, veículo, envio de documentos e acompanhamento. Capturar a foto pela câmera durante o cadastro, com revisão e nova tentativa. Definir como comprovar a origem da foto. | [#7](https://github.com/guihlima96/FairGo/pull/7), [#9](https://github.com/guihlima96/FairGo/pull/9) |
| DA-02 | Parcial | Estrutura de códigos, confirmação e limites preparada. Aprovar métodos e parâmetros. Brevo preparado para homologação de e-mail; SMS adiado em INT-001.2. Ver candidatos e arquitetura de entrega abaixo. Conferência visual administrativa implementada e vinculada a nome, CNH e foto. Decidir tratamento de divergências, retenção dos eventos e política de aprovação para novos cadastros. | [Contrato e decisões da Etapa 5](../etapa-5-driver-admin.md#verificação-de-contatos-e-identidade--da-02) |
| DA-03 | Parcial | Emissão interna para e-mail verificado, substituição, consumo único e revogação de sessões implementados. A solicitação pública mantém 202 uniforme e admite emissão na homologação de e-mail autorizada. Validar a entrega Brevo e decidir prazo, expurgo e revalidação do titular quando várias origens esgotarem o limite de login. A integração real de SMS segue adiada em INT-001.2. Decidir canais autorizados para recuperação, prazo do token e procedimento para perda do contato. O consumo de uso único e a revogação de sessões já existem. | [#8](https://github.com/guihlima96/FairGo/pull/8), [Etapa 5](../etapa-5-driver-admin.md) |
| DA-04 | Parcial | A PR #22 implementa a comunicação por catálogo fechado no próprio cadastro. Definir a comprovação de titularidade para vincular contas a cadastros administrativos legados (distinção na fila acompanhada em `INC-03`). A auditoria técnica geral das PRs #1 a #41 foi consolidada em [AUD-001.0](../auditoria/AUD-001.0.md). | [#6](https://github.com/guihlima96/FairGo/pull/6), [#8](https://github.com/guihlima96/FairGo/pull/8), [AUD-001.0](../auditoria/AUD-001.0.md) |
| DA-05 | Definir e implementar | Consultar fontes autorizadas para autenticidade, suspensão de CNH, situação de CRLV, emissão de antecedentes e laudo quando aplicável. Decidir tratamento da assinatura digital antes da conversão ou verificação com o emissor por identificador. | [#3](https://github.com/guihlima96/FairGo/pull/3), [#7](https://github.com/guihlima96/FairGo/pull/7), [#9](https://github.com/guihlima96/FairGo/pull/9) |
| DA-06 | Decidir | Definir se e quando reavaliar aprovações antigas sem os documentos exigidos no fluxo atual. | [#7](https://github.com/guihlima96/FairGo/pull/7), [#9](https://github.com/guihlima96/FairGo/pull/9) |
| DA-07 | Implementar | Definir a fonte e a atualização dos limites municipais e implementar a revalidação anual agendada de documentos e veículos. | [#3](https://github.com/guihlima96/FairGo/pull/3), [Backend](../../backend/README.md) |

### Sessões Driver

A renovação depende de aprovação de prazos absoluto e de inatividade, rotação, revogação da família de tokens e resposta a reutilizações. O login mantém a sessão de oito horas. [Proposta e limites de autenticação](../etapa-5-driver-admin.md#reforço-da-autenticação-driver)

### Provedores candidatos para DA-02 e DA-03

| Canal | Candidatos para avaliação | Alternativa para expansão |
|---|---|---|
| SMS | SMS Dev e SMSMais | Em aberto |
| E-mail | Resend e Brevo | Amazon SES |

A seleção do fornecedor por canal e as condições comerciais serão avaliadas durante a preparação dos testes reais. Até essa etapa, os testes automatizados usam dados fictícios, sem credenciais de fornecedores, pagamentos ou envios reais. A escolha de um fornecedor de SMS não autoriza recuperação de acesso por SMS. [Arquitetura de entrega substituível](../arquitetura.md#entrega-de-sms-e-e-mail)

### Homologação do login Android — PR #25

Validar no Galaxy S10e a persistência após encerramento do processo, a expiração, a revogação e a perda do túnel USB. Renovação e recuperação por canais externos continuam pendentes em DA-03.

## INT-001.1 e INT-001.2

DA-02 e DA-03 recebem entrega Brevo somente para endereços de homologação explicitamente autorizados. Confirmar o fluxo completo, limites e expiração com a caixa real antes de ampliar a exposição. Registrar saturação da fila, incerteza de entrega e conectividade IPv6. [Roteiro de homologação](../homologacao-email.md)

**INT-001.2 — pendente.** A contratação, homologação e integração real de SMS foram adiadas. Manter o celular sujeito à confirmação e as regras cadastrais vigentes.

## Cadastro Flutter — PR #28

Fluxo disponível para desenvolvimento e homologação interna. Validar no Galaxy S10e; lançamento público depende das pendências regulatórias e operacionais. Nome e contatos começam sem confirmação. SMS continua em INT-001.2. Documentos e análise administrativa permanecem etapas posteriores.

### PR #29 — homologação interna
DA-01: cadastro Flutter homologado no S10e pelo responsável. DA-02: jornada de verificação de e-mail integrada ao perfil, com homologação física pendente. DA-03: solicitação e redefinição pelo aplicativo implementadas; validar recebimento e revogação no roteiro de homologação. Uso público depende das pendências operacionais e regulatórias. SMS segue em INT-001.2.

## Homologação física das PRs #30 e #31

O responsável confirmou no Samsung Galaxy S10e os fluxos de cadastro, login, verificação de e-mail e recuperação de acesso da PR #30. Para a PR #31, confirmou 19/19 testes aprovados, sendo 10/10 de criação de conta, 6/6 de recuperação de acesso e 3/3 de compatibilidade e regressão. Este resultado atualiza o registro de teste físico acima. A [homologação interna](../../apps/driver/README.md#resultado-da-homologação-física-das-prs-30-e-31) cobre os cenários informados. A exposição pública depende das pendências operacionais, de segurança e de conformidade.

### DA-01 — cadastro veicular Flutter
Consulta, criação de placa e edição de dados técnicos disponíveis para homologação interna. Validar o fluxo no Galaxy S10e. Anexar CRLV pelo aplicativo e homologar o fluxo documental completo permanecem pendentes. O município é informado por código; a política territorial continua dependente de ativação separada.

PR #37 — homologação física do Galaxy S10e informada pelo responsável: 28 de 30 testes aprovados. Pendentes a validação efetiva de expiração ou revogação da sessão e a adequação visual ao layout proposto.

DOC-001.1 — Antes de integrar a extração, homologar amostras autorizadas representativas, proteção de dados nos campos livres, sandbox do trabalhador e confirmação do motorista. A extração sintética é independente da aprovação administrativa.

## DOC-001.2 e consolidação pós-PR #41

- **PR #37:** 28/30 na entrega inicial e **29/30 testes aprovados** após a correção visual da PR #39; permanece pendente a validação física efetiva da expiração ou revogação da sessão.
- **PR #38 (`DOC-001.1`):** testes sintéticos aprovados no CI; documentos reais não homologados.
- **PR #39 (`UI-001.1`):** **30/30 testes físicos aprovados** no Samsung Galaxy S10e.
- **PR #40 (`DOC-001.2`):** **homologação física aprovada no Samsung Galaxy S10e**, confirmada pelo responsável com PDFs sintéticos. Não utilizar documentos pessoais reais em nenhuma etapa; documentos reais em operação futura dependerão de privacidade, isolamento e procedimento aprovado.
- **PR #41 (`Java 25`):** integrada à `main` (`0b8465c`), com [CI Backend/Admin aprovado](https://github.com/guihlima96/FairGo/actions/runs/46622796479). Os achados técnicos de segurança Android (`VUL-06`), resiliência de e-mail (`REG-01`), conferência de identidade (`INC-01`–`INC-03`), unicidade de celular (`VUL-07`) e cliente Flutter (`REG-02`, `REG-05`, `INC-04`, `ACP-04`, `TST-04`) seguem planejados nos grupos corretivos de [AUD-001.0](../auditoria/AUD-001.0.md).

## HOM-006.1 — Ciclo de vida da pré-visualização documental (`DOC-002.4`)

| ID | Prioridade | Estado | Descrição, causa raiz e critério de conclusão | Origem |
|---|---|---|---|---|
| `HOM-006.1` | Bloqueadora | Corrigido em `DOC-002.4` — validado fisicamente no Galaxy S10e em 07/12/2026 | Na homologação física da PR #65 (`DOC-002.3`, `1f773e4`) no Samsung Galaxy S10e (Android API 29) em 07/12/2026, a visualização de CNH sintética em PDF encerrou o processo principal duas vezes (`IllegalArgumentException: Service not registered` em `ContextImpl.unbindService` a partir de `PreviewChannel$Job.finish`). **Causa raiz confirmada:** o parâmetro `context` (`MainActivity`) sombreava `this.context` (`ApplicationContext`) no construtor de `PreviewChannel`, registrando `bindService` na `Activity` e chamando `unbindService` no `ApplicationContext`. **Correção (`DOC-002.4`):** uso exclusivo do mesmo `ApplicationContext` em `bindService` e `unbindService`, encerramento idempotente por `Job` (cancelamento, timeout de 12 s, desconexão, `dispose` e callbacks tardios), liberação única do `Semaphore(1)`, resposta única ao Flutter, proteção do processo principal contra falha residual de desconexão e regressão instrumentada na API 29 pelo `PreviewChannel` real. **Re-homologação física concluída em 07/12/2026.** | Homologação física da [#65](https://github.com/guihlima96/FairGo/pull/65) (07/12/2026) |
| `AUD71-06` | Alta | Parcialmente mitigado em `DOC-002.5` — aguardando revisão técnica, reprodução em heap de 16 MiB (se aplicável) e homologação física no Galaxy S10e | Na execução CI [48118442043](https://github.com/guihlima96/FairGo/actions/runs/48118442043) (PR #71) da instrumentação Android API 29 (`growth limit 16777216` / 16 MiB), ocorreu `OutOfMemoryError` ao alocar `8388672` bytes (`8 MiB`). **Hipótese identificada e limitação de reprodução:** `TestMessenger.invoke` em `PreviewInstrumentation` codificava chamadas `render` via `StandardMethodCodec.INSTANCE.encodeMethodCall`, cujo `ExposedByteArrayOutputStream` dobra buffers de `4 MiB` para `8 MiB` no heap Java ao testar `MAX_BYTES + 1`; além disso, `StandardMethodCodec.decodeMethodCall` ainda aloca uma cópia `byte[]` no heap Java ao receber mensagens grandes e, sem `System.gc()`, o emulador atual da API 29 (`Runtime.maxMemory` = `524288 KB` / `512 MiB`) atingiu `32138 KB` antes da coleta observada após o loop (`1299–1413 KB`), não reproduzindo o `growth limit` de `16 MiB` da falha original. **Mitigação (`DOC-002.5`):** liberação antecipada de `Job.data` e do parâmetro `data` em `PreviewChannel.render()` antes de `binder.transact(...)`, codificação direta em `ByteBuffer.allocateDirect` em `PreviewInstrumentation` (paridade validada com `StandardMethodCodec`), comprovação de PDF RC4-128 criptografado (`SecurityException` no `PdfRenderer`) e telemetria por processo em 3 rodadas consecutivas na API 29. | Execução CI [48118442043](https://github.com/guihlima96/FairGo/actions/runs/48118442043) |

## Driver — produto e homologação

- PR #68, Boas-vindas: 13/13 cenários físicos aprovados pelo responsável no Galaxy S10e (Android API 29), sem ressalvas.
- ARQ-FLT-001.1: homologar no mesmo aparelho as transições entre Central, Minha conta, Documentos e Veículos, a retomada, a expiração e o logout.
- Produto: avaliar a possibilidade de remover um veículo da lista do motorista. Regras de titularidade, histórico e apresentação dependem de definição futura.

## Homologação física 18/12/2026 (`DOC-002.7`)

- **Resolvido em código e testes automatizados (pendente de nova homologação física no Galaxy S10e):** revalidação documental individualizada no Admin, preservação de conferências válidas, invalidação de conferência de identidade em troca de CNH/foto, manutenção de acesso à central cartográfica durante regularização (`jaAprovado`), recuperação de EAR/validade na CNH, visualização de foto de perfil e CRLV existentes, correção de orientação EXIF em JPEG, exibição de nome do município conhecido, correção de texto de Ganhos e remoção do truncamento do hint de login.
