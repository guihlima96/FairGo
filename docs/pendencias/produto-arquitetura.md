# Produto e arquitetura

Estes itens vêm da documentação de produto e complementam o levantamento das PRs. Parâmetros em avaliação dependem de decisão registrada na [especificação mestre](../../FAIRGO_SPEC.md).

| ID | Estado | Pendência e resultado esperado | Origem |
|---|---|---|---|
| PA-01 | Decidir | Detalhar os fluxos e permissões ainda ausentes de Passenger, Driver e Admin. Definir os contratos e quando usar REST ou WebSocket. | [Especificação](../../FAIRGO_SPEC.md), [Arquitetura](../arquitetura.md) |
| PA-02 | Decidir | Detalhar ambientes, implantação, observabilidade e requisitos operacionais dos módulos. | [Arquitetura](../arquitetura.md), [Especificação](../../FAIRGO_SPEC.md) |
| PA-03 | Avaliar | Definir classificação final de corridas curtas, médias e longas e avaliar garantia por tempo, tolerância de congestionamento, compensação por minuto excedente e prevenção de dupla compensação. | [Tarifas](../regras-de-tarifas.md) |
| PA-04 | Decidir | Definir a base de cálculo mensal dos cancelamentos do motorista, critérios de justificativa, intensidade e duração da redução de ofertas. | [Cancelamentos](../regras-de-cancelamento.md) |
| PA-05 | Decidir | Definir registro de ausência do passageiro, encerramento da solicitação, falhas de GPS ou conexão, emergências, divergências de identidade, isenções, reembolso e contestação. | [Cancelamentos](../regras-de-cancelamento.md) |
| PA-06 | Decidir | Definir destinação da taxa de cancelamento, eventual comissão e critérios de comprovação e prevenção de duplicidade no ressarcimento de pedágio. | [Cancelamentos](../regras-de-cancelamento.md) |
| PA-07 | Implementar em etapa futura | Planejar campanhas de descontos e cupons conforme a condição de capital de giro documentada. | [Tarifas](../regras-de-tarifas.md) |
| PA-08 | Decidir | Definir como selecionar e trocar o veículo para corridas quando houver vários aprovados, quais verificações adicionais aplicar e quando reavaliar motorista e veículo. | [Consulta consolidada](../etapa-5-driver-admin.md#etapa-54--consulta-consolidada), [#11](https://github.com/guihlima96/FairGo/pull/11) |

## Evolução modular e `AUD-001.0`

- **Proposta C da `ARQ-803` (`ARQ-803.3`) e `ARQ-803.4`:** a `ARQ-803.3` foi entregue na PR #80 (`AutenticacaoDriver`, `ConfiguracaoSenhas`, `VerificadorCredencial` e `CabecalhoAutorizacao`), e a `ARQ-803.4` resolve `ACP-05` (`ProcessoPdf` independente de `PdfSeguro`) e `DUP-02` (`ValidadorPdf` compartilhado dentro do subprocesso); permanecem pendentes o desacoplamento interno dos demais subpacotes de `br.fairgo` (`ACP-01`) e a `ARQ-803.5` (`DUP-03` e controladores documentais) ([AUD-001.0](../auditoria/AUD-001.0.md)).
- **Reuso futuro por Passenger e FairGo Recharge:** preservar o monólito modular e aplicar SOLID, DRY, KISS e YAGNI — reaproveitar mecanismos neutros (núcleo documental, prova de códigos, adaptadores de notificação, cotas, transporte/sessão segura mobile e Design System `UI-001.1`) mantendo políticas de habilitação veicular, biometria de passageiro e regras financeiras/controlador de Recharge isoladas em seus próprios contextos ([identidade conceitual](../identidade-conceitual.md)).

### ARQ-FLT-001.2 — retorno documental e estado autenticado

A consulta do perfil recupera conjuntamente nome, contatos e aprovação. Uma falha transitória no retorno de Documentos mantém Minha conta e oferece nova consulta antes de retornar à central. Uma resposta administrativa sem aprovação mantém a sessão no perfil. HTTP 401 remove a credencial.

AUD69-04: no fluxo de logout, forget cancela o timer e remove a referência à sessão antes da primeira espera pelo armazenamento. O teste mantém a limpeza pendente enquanto o prazo expira e verifica a quantidade de limpezas e a revogação remota.

AUD69-03 permanece como evolução arquitetural posterior da navegação autenticada. A troca das referências visuais diurna e noturna em AUD69-05 foi intencional.
