# FAIRGO • validação administrativa

## Executar localmente

Pré-requisitos: JDK 25, Maven e PostgreSQL. No PowerShell, na raiz do projeto, configure o banco existente ou crie um banco e um usuário proprietário para desenvolvimento. Use uma chave AES de 32 bytes em Base64, estável entre reinícios. Gere-a **uma vez** com Python 3 e armazene a saída em um gerenciador de segredos:

```powershell
python -c "import secrets,base64; print(base64.b64encode(secrets.token_bytes(32)).decode())"
$env:FAIRGO_DB_URL = 'jdbc:postgresql://localhost:5432/fairgo'
$env:FAIRGO_DB_USER = 'fairgo_app'
$env:FAIRGO_DB_PASSWORD = [Net.NetworkCredential]::new('', (Read-Host 'Senha do banco' -AsSecureString)).Password
$env:FAIRGO_DOCUMENT_KEY = [Net.NetworkCredential]::new('', (Read-Host 'Chave Base64 do cofre' -AsSecureString)).Password
mvn -f backend/pom.xml spring-boot:run
```

A inicialização adiciona tabelas às existentes. A chave perdida torna os documentos ilegíveis. Faça backup da chave separado do banco. A troca de chave exige recifrar as imagens existentes.

## Identidade administrativa

O acesso ao painel administrativo (`/admin/login.html` e `/admin/index.html`) utiliza contas individuais em `contas_admin` (e-mail normalizado e senha com PBKDF2-HMAC-SHA256 via `DerivacaoLimitada`), com sessão opaca em `sessoes_admin` entregue por cookie `FAIRGO_ADMIN_SESSAO` (`HttpOnly`, `SameSite=Lax`, `Secure` em HTTPS, validade de 8 horas) e proteção CSRF (`XSRF-TOKEN` / `X-XSRF-TOKEN`). Não há cadastro público nem senhas padrão.

### Criação do primeiro administrador e recuperação local

Execute localmente sem subir o servidor HTTP (a senha é lida do console interativo ou da variável `FAIRGO_ADMIN_SENHA`, nunca por argumento de linha de comando):

```powershell
# Via JAR empacotado (recomendado em servidor/operação):
$jar = (Get-Item backend/target/backend-*.jar | Where-Object Name -notlike '*.original' | Select-Object -First 1).FullName
java -jar $jar `
  --spring.main.web-application-type=none `
  --fairgo.admin.cli=criar `
  --admin.identificador=admin.inicial `
  --admin.nome="Administrador Inicial" `
  --admin.email=admin@fairgo.local

# Via Maven em desenvolvimento:
mvn -f backend/pom.xml spring-boot:run `
  "-Dspring-boot.run.arguments=--spring.main.web-application-type=none --fairgo.admin.cli=criar --admin.identificador=admin.inicial --admin.nome=Administrador Inicial --admin.email=admin@fairgo.local"
```

Para redefinir a senha (revogando todas as sessões anteriores) ou desativar/reativar a conta:

```powershell
# Redefinir senha e revogar sessões:
java -jar $jar `
  --spring.main.web-application-type=none `
  --fairgo.admin.cli=redefinir-senha `
  --admin.email=admin@fairgo.local

# Desativar conta e revogar sessões (ou --fairgo.admin.cli=ativar para reativar):
java -jar $jar `
  --spring.main.web-application-type=none `
  --fairgo.admin.cli=desativar `
  --admin.email=admin@fairgo.local
```

### Homologação local vs produção e transição das credenciais legadas

- **Homologação local (`fairgo.producao=false`):** permite execução em `http://127.0.0.1:8080` com cookies sem `Secure` apenas quando `req.isSecure()` for falso.
- **Produção (`FAIRGO_PRODUCAO=true`):** exige HTTPS, força `Secure=true` nos cookies `FAIRGO_ADMIN_SESSAO` e `XSRF-TOKEN` e **recusa iniciar a aplicação** caso `fairgo.admin.token-legado.habilitado=true` seja habilitado inadvertidamente. Antes de colocar atrás de proxy reverso com terminação TLS, revisar `server.forward-headers-strategy`, restringir acesso direto ao backend e limpar cabeçalhos encaminhados fornecidos pelo cliente na borda (`OS-06`).
- **Transição:** o mecanismo legado `credenciais_admin` (`Authorization: Bearer <token>`) permanece **desabilitado por padrão** (`fairgo.admin.token-legado.habilitado=false`). Caso haja necessidade transitória em ambiente não produtivo, habilite `FAIRGO_ADMIN_TOKEN_LEGADO_HABILITADO=true` apenas temporariamente. Os antigos POST /api/admin/usuarios e POST /api/admin/veiculos mantêm seus corpos, respostas e códigos.

## Conferência manual

Prefixo: `/api/admin/validacao`. Substitua `{alvo}` por `MOTORISTA` ou `VEICULO` e `{id}` pelo UUID do respectivo cadastro.

| Método e caminho relativo | Operação |
|---|---|
| PUT /VEICULO/{id}/dados | JSON com portas (inteiro), arCondicionado (booleano), anoFabricacao e municipio (código IBGE de 7 dígitos). |
| PUT /{alvo}/{id}/documentos/{tipo} | multipart/form-data. Campo arquivo com documento legível de até 4 MiB e 8 milhões de pixels. Para CNH, enviar ear e validade (AAAA-MM-DD). Para os demais, validade quando aplicável. |
| GET /{alvo}/{id} | Situação, dados técnicos e metadados para revisão, incluindo UUID de cada versão atual. |
| GET /{alvo}/{id}/documentos/{revisao} | Download autenticado do JPEG ou da cópia visual em PDF para conferência. |
| GET /{alvo}/{id}/documentos/{revisao}/paginas | Retorna `{"totalPaginas": N}` para documentos PDF em visualização integrada. |
| GET /{alvo}/{id}/documentos/{revisao}/paginas/{pagina} | Renderização isolada da página `1..N` do PDF em `image/jpeg` (`no-store`) para exibição no visor do painel. |
| POST /{alvo}/{id}/decisoes | JSON com situacao, motivo e, para aprovação, documentosConferidos com os UUIDs de todas as revisões obrigatórias e das facultativas conferidas. |
| GET /{alvo}/{id}/historico | Decisões e reaberturas em ordem, com motivo, data do servidor e identidade do token. |

Cada motorista exige CNH definitiva com EAR e validade vigente, antecedentes, FOTO_PERFIL e RESIDENCIA. O toxicológico é facultativo. CNH, CRLV, antecedentes e residência aceitam JPEG e PDF. Foto e toxicológico aceitam JPEG. O limite de 4 MiB vale por envio e o limite de pixels se aplica às imagens. Na aprovação de motorista, envie identidadeConferida=true e os UUIDs das revisões obrigatórias. O painel permite baixar o PDF para leitura. Confira o nome na CNH, a foto frontal própria e a titularidade do comprovante de residência. O histórico registra as revisões conferidas. A verificação automatizada de veracidade e autenticidade junto aos emissores é uma evolução futura. O CRLV pertence ao veículo. A pessoa revisora deve verificar legibilidade, titularidade, correspondência de placa, EAR e conteúdo de cada comprovante antes de incluir sua versão. Descreva o motivo sem números de documento, resultados médicos ou outros dados pessoais. Exemplo de rejeição:

```json
{"situacao":"REJEITADO","motivo":"Imagem ilegível. Solicitar nova foto."}
```

A gravação de evidência após uma decisão reabre o cadastro. O servidor serializa decisões e alterações sobre o mesmo cadastro e rejeita versões documentais substituídas. Clientes antigos que enviam somente as três revisões anteriores recebem 422 na aprovação do motorista. A confirmação manual inclui verificar que a CNH é definitiva, sem campo separado para PPD. Cadastros anteriormente aprovados mantêm a situação. Uma campanha de reavaliação depende de decisão de produto. O histórico devolve revisoes_conferidas como array de UUIDs para novas aprovações de motorista e veículo e null quando não há registro. Dados insuficientes ou inelegíveis retornam 422; nova decisão sobre cadastro já decidido retorna 409.

## Limite municipal

O operador responsável deve conferir a regra municipal e registrar `ibge` e `idade_maxima` em `limites_municipais`. Registre 11 quando tiver verificado que o teto FAIRGO é aplicável. Valores entre 0 e 11 são aceitos. Município sem regra cadastrada bloqueia a aprovação. Na decisão, idade = ano atual em São Paulo menos ano de fabricação, incluindo o limite. Exigem-se quatro ou mais portas e ar-condicionado. Aprovar o veículo não aprova o motorista.

## Teste integrado

Use banco **exclusivo e descartável** com nome terminado em `_test`. A suíte grava cadastros fictícios e regras municipais sintéticas. Inicie o backend como acima apontando FAIRGO_DB_URL para esse banco. Em outro terminal configure PGHOST, PGPORT, PGDATABASE, PGUSER e, se necessário, PGPASSWORD para o mesmo banco. A conta de teste deve poder provisionar regras e credenciais. Defina PSQL com o caminho do executável se ele estiver fora do Path.

```powershell
$env:FAIRGO_TEST_URL = 'http://127.0.0.1:8080'
python backend/tests/test_validacao.py
```

## Operação e dependências externas

Documentos ficam em PostgreSQL como bytes cifrados com AES-256-GCM, nonce aleatório por gravação e vínculo autenticado ao cadastro e tipo. O servidor identifica, decodifica e recodifica JPEG, descartando metadados e o nome original. Para PDF, um processo separado renderiza até dez páginas e reconstrói um arquivo com imagens das páginas. A cópia visual descarta metadados originais, ações, anexos e links interativos. Assinaturas digitais do original não são preservadas. A entrada e a saída trafegam por pipes em memória. A conversão ocorre antes da transação que grava a revisão e reabre o cadastro. A coluna formato identifica JPEG e PDF nas novas gravações. Documentos JPEG anteriores e cópias PDF já normalizadas continuam legíveis. PDFs brutos da versão intermediária de desenvolvimento exigem reenvio. Cada conversão tem até 15 segundos, heap de 160 MiB, lado maior de até 1800 pixels e saída de até 4 MiB. Há duas conversões simultâneas por instância. Cópias acima de 4 MiB retornam HTTP 413. O processo filho compartilha as permissões de disco e rede do usuário do backend. Em produção, use container com usuário sem privilégios, escrita restrita e rede limitada aos serviços necessários. Antes de liberar o Driver, valide manualmente legibilidade e tempo de conversão no ambiente de destino com CNH digital e comprovante digitalizado autorizados, incluindo documento de dez páginas. Registre apenas tempos, tamanhos e resultado da leitura. Downloads administrativos usam no-store. Dados completos de CNH, CRLV e laudos permanecem dentro da imagem. Não registrar tokens, imagens ou corpos multipart nos logs.

Em produção use HTTPS, banco em rede privada, cofre de segredos e backup testado. Aplique, em ordem, `schema.sql`, `validacao.sql`, `driver.sql`, `identidade.sql` e `admin_auth.sql` com credencial de migração e defina SPRING_SQL_INIT_MODE=never na aplicação. Conceda à conta da API SELECT/INSERT/UPDATE em `contas_admin` (ou SELECT/UPDATE conforme política de provisionamento), SELECT/INSERT/DELETE em `sessoes_admin`, SELECT em `limites_municipais`, SELECT/INSERT em `decisoes_cadastro`, uso na sequência e apenas as permissões de leitura e gravação necessárias nas tabelas de cadastro. Restrinja provisionamento e alteração do histórico a funções operacionais separadas.

A conferência é manual. Autenticidade, suspensão de CNH, situação oficial de CRLV, emissão de antecedentes e confirmação do laudo dependem de consulta ao emissor ou de integração autorizada. Também ficam para operação posterior atualização oficial por município, antivírus externo, política de retenção e revalidação anual agendada. O status reflete a última decisão registrada.

## API do motorista

A API `/api/driver` oferece cadastro, login, consulta ao próprio perfil e logout. O pedido de recuperação tem resposta uniforme. A emissão interna para e-mail verificado está disponível ao serviço. A solicitação pública permanece sem emissão até integrar a entrega. O [contrato da Etapa 5.2](../docs/etapa-5-driver-admin.md) descreve rotas, corpos e códigos HTTP.

Na conta de execução do backend, acrescente às permissões do Admin:

| Tabela | Permissões para o Driver |
|---|---|
| usuarios | SELECT e INSERT para o perfil do motorista |
| contas_driver | SELECT e INSERT. Conceder `UPDATE (senha_hash)` para redefinição de senha, `UPDATE (email_verificado)` para confirmação e invalidação do e-mail e `UPDATE (celular_verificado)` para confirmação do celular. |
| sessoes_driver | SELECT, INSERT e DELETE para autenticação, expiração e logout |
| limites_driver | SELECT, INSERT, UPDATE em contador e ate e DELETE para contabilizar e limpar tentativas |
| recuperacoes_driver | SELECT, INSERT, UPDATE de digest, vinculo e expira_em para substituição, e DELETE para consumo ou invalidação |

Use uma credencial de migração separada para a estrutura. A emissão futura de tokens e a marcação de contatos verificados dependem de fluxos próprios.

Com o backend apontado para o banco descartável terminado em `_test`, execute `python backend/tests/test_driver.py` na raiz. A suíte limpa os contadores de tentativas ao iniciar. Use o banco exclusivamente para essa suíte durante a execução.

## Testes automáticos e painel

O workflow Testes do FairGo Admin executa Maven e a suíte HTTP em cada push e pull request, usando PostgreSQL descartável e uma chave de documentos gerada para a execução. A aba Actions mostra os resultados.

Com o backend iniciado, abra http://127.0.0.1:8080/admin/index.html. Informe o token individual do administrador, o tipo e o UUID do cadastro. A consulta mostra situação, documentos cadastrados e histórico. Limpar encerra a consulta e remove o token do formulário.

### Análise de pendências

Informe o token e clique em **Carregar pendentes**. A fila identifica motoristas pelo nome e veículos pela placa. Selecione o cadastro e abra os documentos para conferência. A imagem fica disponível dentro da página durante a análise. Para aprovar, marque os documentos conferidos. Para ambas as decisões, informe uma justificativa e confirme. A fila, a situação e o histórico são recarregados após a decisão. Cadastros já decididos continuam disponíveis em **Consultar por ID**.

O GitHub Actions também executa tests/test_painel.py em Chrome com cadastros e JPEG fictícios no banco exclusivo da suíte. O teste simula rejeição de motorista e aprovação de veículo.

## Veículos e documentos pelo Driver

O [contrato da Etapa 5.3](../docs/etapa-5-driver-admin.md) descreve as rotas autenticadas de veículos e documentos. Elas usam as mesmas tabelas, permissões de gravação, cofre e histórico do fluxo administrativo existente. Para testar a integração com o banco exclusivo, execute `python backend/tests/test_driver_documentos.py` na raiz, após iniciar o backend.

### Consulta de situação do Driver

`GET /api/driver/me/situacao` recebe o Bearer Driver e reúne a análise do titular e dos seus veículos. O [contrato REST da Etapa 5.4](../docs/etapa-5-driver-admin.md#etapa-54--consulta-consolidada) especifica os campos, as revisões e a tabela de pré-elegibilidade.

### Verificação de contatos do Driver

Aplicar a atualização aditiva de `driver.sql` com a conta de migração. A conta da API precisa de SELECT, INSERT, UPDATE e DELETE em `desafios_contato_driver` e UPDATE nas colunas `email_verificado` e `celular_verificado` de `contas_driver`. A confirmação também bloqueia as linhas da conta e do usuário, usando as permissões de bloqueio já necessárias à análise administrativa. A variável opcional `FAIRGO_CONTACT_KEY` contém 32 bytes aleatórios em Base64, distintos da chave documental. A ausência dessa chave mantém a confirmação indisponível. A configuração de uma chave, por si só, não ativa envios. O contrato, os limites técnicos e as decisões de ativação estão na [Etapa 5](../docs/etapa-5-driver-admin.md#verificação-de-contatos-e-identidade--da-02).

### Conferência de identidade

Aplicar `identidade.sql` após os scripts de cadastro, validação e Driver, com a conta de migração. A tabela é aditiva. A versão inicial do nome é 1 em cadastros novos e anteriores. O gatilho incrementa a versão quando o nome muda. Os leitores de /me e /me/situacao passam a usar a projeção `identidade_motorista_atual`. A conta de execução requer SELECT na projeção, SELECT e INSERT em `conferencias_identidade` e acesso à sequência de inserção conforme os privilégios do banco. Reservar a alteração de esquema e a manutenção da tabela de auditoria à conta de migração. Conservar os privilégios de leitura e bloqueio já usados na validação. Não conceder UPDATE ou DELETE no histórico à conta da API.

A auditoria contém o nome conferido e referências históricas, restritos ao Admin. As consultas Driver devolvem indicadores, sem esses metadados administrativos. O painel permite registrar e rever pareceres na seção de conferência visual. [Contrato da conferência](../docs/etapa-5-driver-admin.md#conferência-administrativa-de-identidade-e-nome)

Aplicar a atualização aditiva de `driver.sql` antes de iniciar a versão com o novo emissor. Credenciais antigas sem vínculo demonstrável são recusadas e podem ser substituídas pelo emissor interno. Os gatilhos usam os privilégios do papel que executa a operação. Ao alterar `usuarios.email`, esse papel precisa de `UPDATE (email)` em `usuarios` e de `UPDATE (email_verificado)` em `contas_driver` para que o primeiro gatilho revogue a verificação. Tanto nessa troca quanto na revogação direta de `contas_driver.email_verificado`, o gatilho de invalidação precisa de `DELETE` em `recuperacoes_driver`. Os filtros por titular também exigem `SELECT (usuario_id)` nas tabelas consultadas pelos gatilhos, já coberto pelas permissões de leitura da tabela acima. Os parâmetros de produção e o expurgo de credenciais vencidas seguem em DA-03.

A API Driver usa o par da conexão TCP para a cota de origem. O padrão explícito é `server.forward-headers-strategy=none`. A suíte HTTP de autenticação usa conexões de loopback IPv4 com endereços de origem em 127.0.0.0/8 e o banco descartável exclusivo. [Orçamentos de login, proxy e sessões](../docs/etapa-5-driver-admin.md#reforço-da-autenticação-driver)

### Calibração e métricas de login

Cada ambiente pode configurar `fairgo.login.<escopo>.maximo` e `fairgo.login.<escopo>.segundos`. Os padrões são rajada 2/10, par 4/900, conta 8/900, origem 40/900 e global 600/60 (quantidade/segundos). Por exemplo, `FAIRGO_LOGIN_GLOBAL_MAXIMO` e `FAIRGO_LOGIN_GLOBAL_SEGUNDOS` ajustam o orçamento global. Usar inteiros positivos e configuração uniforme entre réplicas. A leitura ocorre na inicialização: reinicie as instâncias para aplicar as alterações, sem recompilar. Janelas abertas conservam seu vencimento. Antes da exposição pública, calibrar em carga mantendo a cota do par inferior à da conta e dimensionando a origem para redes compartilhadas.

Com JMX do Spring habilitado no ambiente (`SPRING_JMX_ENABLED=true`), o MBean local `br.fairgo:type=LoginDriver` fornece totais cumulativos por instância de pedidos de login, respostas 401 e 429, pedidos com cabeçalhos encaminhados, tempo total de login, reservas globais tentadas e tempo total da consulta de reserva global. Os tempos são expressos em nanossegundos. Use diferenças entre amostras para calcular taxas e latências médias. A duração da reserva inclui execução SQL e espera por bloqueio; é um indicador indireto de contenção. O backend ignora os cabeçalhos encaminhados e conta somente sua presença. Rejeições feitas antes de o pedido chegar ao backend devem ser medidas no proxy. As métricas não usam rótulos por pessoa, endereço ou credencial e reiniciam com o processo.

### Organização da fila administrativa

Com um token Admin válido, **Atualizar fila** consulta `GET /api/admin/validacao/fila`. O filtro de tipo se aplica às quatro listas e seus totais. Cada item informa ID, tipo, nome ou placa, situação, prontidão, tipos obrigatórios enviados e ausentes e, para veículos, presença dos dados técnicos. O endpoint anterior `/pendentes` mantém seu contrato.

O painel consulta uma única projeção PostgreSQL e conta seus itens por grupo. Com a página visível, atualiza a fila a cada 15 segundos e imediatamente após uma decisão no painel. Uma atualização da fila preserva a análise em andamento e as revisões abertas pelo administrador.

Cadastros pendentes ficam em incompletos ou prontos para análise. Os já decididos aparecem conforme a situação registrada. A prontidão considera presença dos quatro documentos obrigatórios do motorista ou, no veículo, CRLV e dados técnicos. Autenticidade, elegibilidade, titularidade e conferência visual continuam sujeitas às verificações próprias. O toxicológico é facultativo.

### E-mail transacional de homologação

O backend inicia com e-mail e SMS desativados. Para habilitar o Brevo em homologação, configurar as variáveis de remetente, credencial e lista explícita de destinatários no servidor. As permissões SQL existentes atendem aos fluxos de emissão e consumo. [Configuração e roteiro de validação](../docs/homologacao-email.md)

## DOC-001.2 — CRLV-e em homologação interna

A análise documental inicia desativada por padrão (`fairgo.crlv.homologacao=false`) e informa sua disponibilidade ao cliente pelas respostas de veículos via cabeçalho `X-FairGo-Crlv-Assistido`. Em processo exclusivo de homologação, configurar `FAIRGO_CRLV_HOMOLOGACAO=true` e reiniciar com bind `127.0.0.1`. Para desligar, remover a variável e reiniciar. Não encaminhar por proxy público. Usar somente PDFs sintéticos; não enviar credenciais ou documentos nos logs. O envio manual legado (`PUT /api/driver/veiculos/{id}/crlv` sem `X-FairGo-Analise`) permanece compatível mesmo com a análise desativada e encaminha o arquivo diretamente à sanitização e cifra no Cofre, sem extração textual; portanto, a existência de revisão de CRLV não implica que o anexo tenha passado pela extração assistida. A cota técnica inicial do fluxo assistido é de 12 análises/confirmações por titular a cada 15 minutos; dois subprocessos PDF simultâneos por instância, até 15 segundos, 160 MiB de heap e 16 MiB de memória direta por filho. Multipart em memória, até 4 MiB por arquivo e dez páginas. O subprocesso usa pipes e ambiente reduzido, mas herda permissões de SO. Antes de qualquer documento real, aprovar avaliação de privacidade e procedimento e implantar isolamento de filesystem, privilégios e rede.

### SEC-001.1 — orçamento de CPU por JVM

Configurar `FAIRGO_PBKDF2_CONCORRENCIA` (propriedade `fairgo.pbkdf2.concorrencia`, inteiro positivo). O padrão 2 admite dois cálculos simultâneos e restringe o paralelismo inicial em máquinas pequenas. Calibrar em homologação com a quota real de CPU, latência p95 de login/cadastro/reset e frequência de 429. Cada réplica tem seu próprio limite. Saturação recusa imediatamente, sem fila, com HTTP 429 vazio; as cotas de tentativas continuam independentes. O cliente Flutter já trata 429. Nunca incluir identificadores, credenciais ou tokens em telemetria de carga.

### SEC-001.2 — cotas da verificação de contatos

Em cada janela fixa, a emissão admite inicialmente 20 solicitações por endereço da conexão e 60 no sistema em 60 segundos. A confirmação admite 60 e 240 em 60 segundos. Configure os inteiros positivos FAIRGO_CONTATO_EMISSAO_ORIGEM, FAIRGO_CONTATO_EMISSAO_GLOBAL, FAIRGO_CONTATO_EMISSAO_SEGUNDOS e os equivalentes FAIRGO_CONTATO_CONFIRMACAO_ORIGEM, FAIRGO_CONTATO_CONFIRMACAO_GLOBAL e FAIRGO_CONTATO_CONFIRMACAO_SEGUNDOS. As chaves são compartilhadas entre réplicas no mesmo PostgreSQL. Aplicar os mesmos parâmetros a todas as instâncias.

O orçamento menor de emissão limita despesa potencial de entrega. O maior de confirmação acomoda correções de digitação e redes com NAT. São valores iniciais para homologação. Calibrar conforme volume legítimo por origem, custo de entrega, taxa de 429 e espera na linha global do PostgreSQL. A API usa o endereço da conexão; atrás de proxy, seus usuários podem compartilhar a mesma cota. As duas reservas confirmam juntas antes do fluxo documental de contato. Recusas posteriores do canal, destinatário ou provedor não devolvem reservas. Solicitações autenticadas acima de qualquer limite recebem 429.

### SEC-001.3 — cotas de upload manual, sessões Driver e tentativas Admin

- **Uploads manuais:** `fairgo.upload.manual.maximo` (padrão `20`, faixa `1..10000`) e `fairgo.upload.manual.segundos` (padrão `900`, faixa `1..86400`). Acomoda o envio e eventuais correções dos cinco tipos de motorista mais CRLVs manuais sem abrir espaço para abuso contínuo de sanitização/cifra; a recepção multipart em memória ainda ocorre antes da cota. Não altera a cota própria do CRLV-e assistido (`12/900s`).
- **Sessões simultâneas Driver:** `fairgo.sessao.maximo` (padrão `3`, faixa `1..100`). Permite até três aparelhos/sessões simultâneas por motorista; ao exceder, revoga na mesma transação as sessões mais antigas (critério `expira_em DESC, digest DESC`).
- **Autenticação Admin:** `fairgo.admin.tentativas.maximo` (padrão `20`, faixa `1..10000`) e `fairgo.admin.tentativas.segundos` (padrão `300`, faixa `1..86400`). Aplica-se somente a `/api/admin/**` pelo endereço efetivo da conexão (`req.getRemoteAddr()`). Requisições autenticadas com sucesso devolvem a reserva à janela original; falhas 401 consomem o orçamento e ao atingir o teto retornam 429 antes da consulta ao banco. Em redes compartilhadas (NAT ou proxy sem encaminhamento confiável), administradores legítimos podem ser bloqueados temporariamente por erros de terceiros na mesma origem até a expiração automática da janela. Em múltiplas instâncias sobre o mesmo PostgreSQL, manter valores idênticos em todas as réplicas.
