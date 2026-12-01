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
