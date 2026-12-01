# Auditorias Técnicas do FairGo

Registro consolidado de auditorias independentes de segurança, regressões, consistência contratual, arquitetura, cobertura de testes e governança do repositório **FairGo**.

As regras de negócio aprovadas permanecem centralizadas na [especificação mestre](../../FAIRGO_SPEC.md). Este diretório registra diagnósticos verificados contra o código-fonte e o planejamento corretivo submetido à autorização do responsável, sem alterar contratos REST, esquema de dados ou regras comerciais vigentes.

## Registros publicados

| Código | Base analisada | Abrangência | Situação | Documento |
|---|---|---|---|---|
| `AUD-001.0` | `main` em `0b8465c` (pós-PR #41, CI [`46622796479`](https://github.com/guihlima96/FairGo/actions/runs/46622796479) aprovado) | Auditoria geral acumulada das PRs #1 a #41 (backend Java 25 / Spring Boot 3.5.7, SQL/migrações, painel Admin, app Flutter/Android, suítes JUnit/Python/Flutter, workflows de CI e governança documental) | Consolidada para revisão; execução das correções funcionais aguarda PRs próprias autorizadas | [Consolidação e planejamento corretivo](AUD-001.0.md) |

## Síntese da `AUD-001.0`

| Família | Prefixo | Total | Alta | Média | Baixa | Escopo |
|---|---|---:|---:|---:|---:|---|
| Vulnerabilidades | `VUL-01` a `VUL-07` | 7 | 2 | 4 | 1 | Contenção de CPU (PBKDF2), cotas por origem/titular, CSP no painel Admin, supply chain de Actions, ciclo SAF/Keystore Android e unicidade de celular |
| Regressões e falhas funcionais | `REG-01` a `REG-05` | 5 | 1 | 4 | 0 | Falhas de entrega Brevo em verificação/recuperação, código morto no Flutter, instrução obsoleta no guia Admin, ordenação de métricas de login e erros `5xx` no cadastro |
| Inconsistências | `INC-01` a `INC-06` | 6 | 1 | 4 | 1 | Conferência de identidade vs aprovação Admin, coluna legada `nome_verificado`, motoristas sem `contas_driver`, validações cliente/servidor, relógios SQL e higiene de arquivos |
| Duplicações | `DUP-01` a `DUP-04` | 4 | 0 | 3 | 1 | Filtros Bearer Admin/Driver, validação estrutural de PDF, reextração em subprocesso no CRLV-e assistido e normalizações/regexes repetidas |
| Acoplamentos | `ACP-01` a `ACP-05` | 5 | 1 | 3 | 1 | Concentração no pacote `br.fairgo`, metadados físicos em `Alvo`, injeção entre controllers, classes monolíticas no Flutter e ciclo `ProcessoPdf`/`PdfSeguro` |
| Cobertura de testes | `TST-01` a `TST-05` | 5 | 1 | 3 | 1 | Ausência de `MockMvc`/`spring-boot-starter-test`, skips condicionais por ambiente, falta de JaCoCo/`--coverage`, ramos críticos sem teste e acoplamento temporal no Selenium |
| Governança e histórico | `GOV-01` a `GOV-05` | 5 | 0 | 2 | 3 | Referência histórica Java 17/25 e `.vscode/settings.json` na PR #41, coexistência JDK 25/JDK 17 e instrumentação de testes, índice de pendências, branches remotas e `ARQ-803` C |
| **Total** | — | **37** | **6** | **23** | **8** | Detalhamento individual, matriz completa e 8 grupos corretivos em [AUD-001.0.md](AUD-001.0.md) |

## Diretrizes de uso nas próximas frentes

1. **Autoridade normativa.** Nenhuma recomendação de auditoria altera regras comerciais aprovadas sem decisão explícita registrada em [FAIRGO_SPEC.md](../../FAIRGO_SPEC.md).
2. **Rastreabilidade sem duplicação.** As decisões abertas de produto, operação e conformidade continuam em [docs/pendencias/](../pendencias/README.md) e [docs/compliance/](../compliance/README.md); cada PR corretiva deve citar os IDs `VUL`/`REG`/`INC`/`DUP`/`ACP`/`TST`/`GOV` atendidos e atualizar a coluna de referência futura em [AUD-001.0.md](AUD-001.0.md).
3. **Arquitetura e princípios.** Preservar o [monólito modular](../arquitetura.md) e aplicar SOLID, DRY, KISS e YAGNI: extrair abstrações compartilhadas com **FairGo Passenger** e **FairGo Recharge** apenas quando houver contrato concreto e invariantes equivalentes comprovadas em testes.
4. **Privacidade em homologação.** Manter todos os ensaios documentais e de dispositivos físicos restritos a credenciais, contas e arquivos **estritamente sintéticos/fictícios**, vedado o uso de documentos pessoais reais.
