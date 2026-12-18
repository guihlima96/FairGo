# Cadastro e segurança

## Identificação do passageiro

O passageiro deve anexar um documento de identidade. O nome real exibido ao motorista deve corresponder ao nome do documento apresentado.

## Pendências para definição

Devem ser decididos antes de implementar os fluxos correspondentes:

- Demais dados obrigatórios e opcionais para cada tipo de conta.
- Processo de criação, atualização, recuperação e encerramento de conta.
- Verificação de identidade, contato ou documentos, incluindo escopo e responsáveis.
- Métodos de autenticação e políticas de sessão e recuperação de acesso.
- Permissões de cada módulo e regras de autorização no backend.
- Tratamento de dados pessoais, consentimento, retenção, exclusão e atendimento a solicitações.
- Registro e resposta a eventos de segurança, incidentes e tentativas suspeitas.
- Requisitos específicos para acesso administrativo e auditoria.

Os itens acima são pendências de produto e engenharia, não controles já implementados nem regras definitivamente aprovadas. As decisões devem ser validadas e documentadas antes de orientar a implementação. A escolha de Java/Spring Boot, Flutter, PostgreSQL, REST e WebSocket, por si só, não determina como esses controles serão realizados.

## Requisitos de habilitação e veículos — regras aprovadas

### Dados e documentos do motorista

- Informar nome completo, número de celular ativo, e-mail e CPF. Verificar nome e contatos durante o cadastro. Os métodos de verificação estão em aberto.
- Tirar a foto de perfil pela câmera durante o cadastro. A foto deve ser frontal, nítida, sem óculos escuros e distinta da foto da CNH. O fluxo do motorista deve oferecer captura e nova tentativa pela câmera, sem seleção da galeria ou de arquivos existentes.
- Apresentar comprovante de residência em nome do motorista.
- O motorista deverá apresentar CNH definitiva e válida (PPD não aceita) com a observação EAR (Exerce Atividade Remunerada).
- O motorista deverá anexar o CRLV atualizado do veículo.
- A documentação deverá ser verificada antes da aprovação do cadastro.
- A verificação de identidade e a de antecedentes criminais são obrigatórias. O exame toxicológico é facultativo nesta etapa. Sua ausência permite concluir a análise e aprovar o cadastro quando os requisitos obrigatórios forem atendidos.
- Aceitar JPEG ou PDF para cada um destes documentos: CNH digital ou física, CRLV e comprovante de residência. O comprovante de antecedentes criminais também poderá ser enviado em PDF.

### Requisitos mínimos do veículo

- Possuir no mínimo quatro portas.
- Possuir ar-condicionado.
- Ter até 10 anos de uso, calculados pelo ano de fabricação.
- Será permitido um ano adicional de operação, totalizando até 11 anos de uso.
- Veículos com 12 anos ou mais não poderão realizar corridas.

### Cálculo da idade do veículo

Idade do veículo = ano atual - ano de fabricação.

Exemplo para 2026:

- Fabricado em 2016: 10 anos, permitido.
- Fabricado em 2015: 11 anos, permitido no ano adicional.
- Fabricado em 2014: 12 anos, não permitido.

A elegibilidade será recalculada anualmente.

Caso a legislação municipal estabeleça limites mais restritivos, deverão prevalecer as exigências legais aplicáveis.

### Validação pelo sistema

O FAIRGO deverá:

1. Verificar a validade da CNH e a presença da observação EAR.
2. Validar o CRLV e identificar o ano de fabricação.
3. Verificar os requisitos mínimos do veículo.
4. Calcular automaticamente a idade do veículo.
5. Impedir a ativação de veículos que ultrapassem o limite permitido.
6. Notificar o motorista antes do encerramento do período de elegibilidade.

**Status:** requisitos aprovados para o FAIRGO, sujeitos à conformidade com a legislação aplicável.

## DOC-001.2 — CRLV-e em homologação interna

Homologação sintética (desativada por padrão) com extração assistida de placa e ano de fabricação. O motorista confere os dados antes de cadastrar a placa, salvar a ficha técnica sem edições pendentes e confirmar o anexo. O fluxo manual legado de envio documental permanece ativo e independente do extrator, portanto a presença de revisão de CRLV anexada não indica que o documento tenha passado por extração automática. Autenticidade, licenciamento e aprovação administrativa continuam independentes. O exercício do documento não fornece validade.

## SEC-002.0

O contrato de sessão rotativa, as cotas e as decisões de ativação estão em [Arquitetura](arquitetura.md#sec-0020--sessão-persistente-driver). O acesso do aplicativo atual continua com expiração de oito horas. A adesão futura depende de armazenamento protegido do par, renovação coordenada e tratamento de resposta perdida. O logout ou a recuperação revogam também as credenciais de renovação correspondentes.

## VEI-001.1 — Desvinculação lógica de veículos

- **Desvinculação lógica (`DELETE /api/driver/veiculos/{id}`):** operação autenticada, transacional (`FOR UPDATE`) e idempotente (`204 No Content`), com validação de titularidade (`404` para veículo inexistente ou pertencente a outro motorista). Registra `desvinculado_em` e `desvinculado_por` sem exclusão física.
- **Preservação cadastral e documental:** a situação de aprovação (`situacao`), ficha técnica (`dados_veiculo`), documentos (`documentos_cadastro`), revisões e decisões administrativas (`decisoes_cadastro`) permanecem íntegros. Veículos desvinculados deixam de aparecer em `GET /api/driver/veiculos`, `GET /api/driver/me/situacao` e no cálculo de `preElegibilidade`, e ficam bloqueados para novas edições ou envios documentais pelo motorista (`404`).
- **Administração e concorrência.** O serviço compartilhado lê o vínculo com `FOR UPDATE` na transação da decisão, edição ou gravação de CRLV. O preparo documental acontece antes do bloqueio. Se a desvinculação vencer a disputa, mutações administrativas recebem 409 e as do Driver recebem 404. Uma decisão anterior permanece no histórico.
- **Consulta histórica.** A fila padrão e os pendentes excluem desvinculados. O painel solicita `GET /api/admin/validacao/fila?incluirDesvinculados=true` e exibe os veículos em grupo próprio, com acesso aos documentos e decisões, sem ações de análise.
- **Falha de consulta após remoção.** Após 204, o Driver fecha o detalhe e mantém a confirmação. Se a lista falhar, Atualizar lista executa apenas GET. A confirmação prévia informa a indisponibilidade do recadastro da placa.
- **Obrigação futura.** Ao implementar corridas, será necessário impedir a desvinculação durante corrida ativa e coordenar o bloqueio com o início de uma corrida. Esse controle ainda não existe.
- **Unicidade da placa e políticas propostas para aprovação:** a restrição `UNIQUE` em `placa` é mantida; a desvinculação não libera a placa para outro motorista nem transfere documentos/aprovações. Ficam submetidas à aprovação: (1) *recadastro pelo mesmo motorista* via reativação explícita com nova conferência cadastral/documental; (2) *transferência de titularidade* somente após comprovação documental e aprovação administrativa; e (3) *contestação de titularidade* via abertura de disputa administrativa com preservação integral de evidências.

## DOC-002.7 — Revalidação documental individualizada e regularização

- **Revalidação individualizada (`ValidacaoAdmin`, `painel.js`):** ao substituir um documento, apenas a nova revisão passa a exigir conferência visual. As revisões inalteradas presentes na última decisão `APROVADO` (`revisoesConferidasAnteriores`) são preservadas automaticamente quando houver evidência explícita; cadastros legados sem `revisoes_conferidas` não presumem conferência individual.
- **Conferência de identidade:** permanece vigente (`identidadeConferidaVigente`) apenas enquanto `versaoNome`, `revisaoCnh` e `revisaoFoto` corresponderem ao último parecer `CONFERE` em `conferencias_identidade`. A substituição de `CNH` ou `FOTO_PERFIL` invalida a conferência vigente.
- **Acesso à central durante regularização:** `/api/driver/me` informa `jaAprovado` (baseado em aprovação atual ou histórico `APROVADO`), permitindo acesso à central cartográfica durante regularização documental com aviso objetivo de pendência e bloqueio operacional de corridas e disponibilidade online.
- **Leitura de documentos próprios e EXIF:** `GET /api/driver/me/documentos/{tipo}` e `GET /api/driver/veiculos/{id}/crlv` permitem ao titular visualizar foto de perfil, documentos pessoais e CRLV já enviados (respeitando titularidade e vínculo ativo). `JpegSeguro` e `PreviewService` aplicam orientação EXIF ao decodificar imagens JPEG.
