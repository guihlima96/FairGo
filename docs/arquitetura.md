# Arquitetura do FairGo

## Decisão e escopo

O FairGo evolui como um **monólito modular**. Admin, Driver e Passenger são frentes do produto. A base após a PR #19 (`9efa32b`) tinha um backend Java 17 com Spring Boot 3.5.7, um artefato Maven e um banco PostgreSQL; na PR #41 (`0b8465c`), o runtime do backend foi atualizado para Java 25. Os fluxos da aplicação ficam em `br.fairgo`; o núcleo documental ocupa o subpacote `br.fairgo.documentos`. Os limites descritos abaixo orientam mudanças incrementais dentro dessa aplicação.

| Frente | Implementação na base de referência | Evolução prevista |
|---|---|---|
| Admin | Painel HTML/JavaScript em `/admin/index.html` e API REST em `/api/admin/**`. Cadastra pessoas e veículos, consulta evidências, registra decisões e audita a conferência visual de identidade. | Evolução das ferramentas de análise e revalidação. |
| Driver | API REST em `/api/driver/**` para contas, sessões, veículos, documentos, confirmação de contatos e consulta de situação e identidade. | Entrega real de códigos e tokens, ativação das políticas aprovadas e evolução do cliente Flutter. |
| Passenger | O Admin pode cadastrar um usuário com perfil `PASSAGEIRO`. | Aplicativo Flutter e operações próprias do passageiro. |

Corridas, tarifas e cancelamentos têm documentação de produto. O uso de WebSocket depende de um caso de uso definido. Consulte a [especificação](../FAIRGO_SPEC.md) e o [contrato REST Driver/Admin](etapa-5-driver-admin.md).

## Como o cadastro funciona hoje

O painel e os clientes Driver usam controladores HTTP distintos. Spring Security aplica as permissões de cada frente. A persistência usa SQL explícito com `JdbcTemplate`. Configuração e inicialização do banco ficam em [resources](../backend/src/main/resources/), nos scripts `schema.sql`, `validacao.sql`, `driver.sql` e `identidade.sql`.

| Responsabilidade | Componentes atuais | Dependências importantes |
|---|---|---|
| Criar pessoa e conta | `CadastroAdmin`, `ContaDriver` | Ambos gravam em `usuarios`. O autocadastro cria também a conta Driver na mesma transação. O cadastro administrativo legado tem fluxo próprio. |
| Autenticar e autorizar | `Seguranca`, `SegurancaDriver`, `AutenticacaoAdmin`, `AutenticacaoDriver`, `ContaDriver` | Admin e Driver usam papéis, tokens, cookies/CSRF e consultas distintos. Compartilham `ConfiguracaoSenhas`, `VerificadorCredencial`, `TokenOpaco` (núcleo JDK) e `CabecalhoAutorizacao` (camada HTTP). |
| Cadastrar veículo e receber evidências | `CadastroAdmin`, `CadastroVeiculoDriver`, `ValidacaoAdmin`, `CadastroCompartilhado` | As duas frentes usam o mesmo serviço de escrita para veículo, dados técnicos e documentos. O serviço usa o cofre e mantém a reabertura e o histórico. |
| Preparar e proteger documentos | `Cofre`, `PdfSeguro` | O adaptador Cofre aplica a política FAIRGO e delega o processamento e a cifra ao pacote documentos. |
| Decidir e consultar | `ValidacaoAdmin`, `SituacaoDriver` | A decisão administrativa verifica as revisões atuais. A consulta Driver usa uma transação de leitura consistente e apresenta a situação do titular e de seus veículos. |

Na substituição documental, a aplicação verifica o titular, prepara o arquivo e só então bloqueia o cadastro para reconferir a titularidade e gravar a revisão. Quando aplicável, a mesma transação reabre o cadastro e registra o evento. O histórico referencia as revisões conferidas. A consulta de pré-elegibilidade considera motorista e veículo próprio aprovados e devolve `autorizadoParaCorridas=false`. Esses comportamentos são referências de compatibilidade em futuras extrações. [Código do backend](../backend/src/main/java/br/fairgo/)

## Organização para reaproveitamento

| Candidato | Responsabilidade aproveitável em outro produto | Política que pertence ao FairGo |
|---|---|---|
| Cadastro e contas | Identificação da conta, normalização de contatos, sessões e recuperação de acesso. | Perfil de mobilidade, vínculo com cadastros legados e condições de acesso Driver. |
| Verificação de contatos | Emissão interna e confirmação de desafios por canal, com registro do resultado. | Contatos exigidos, ordem das etapas do motorista e critérios para verificar o nome. |
| Documentos | Preparação de arquivos, limites de processamento, cifragem e leitura autorizada. | CNH, EAR, CRLV, formatos por tipo e evidências exigidas por cadastro. |
| Análise administrativa | Registro de decisão, responsável, momento, motivo e revisões conferidas. | Critérios de aprovação, vínculo do veículo, limites municipais e pré-elegibilidade. |

**Resultado do cadastro e placa.** Admin, Driver e o serviço de cadastro usam o record `ResultadoCadastro` ao devolver `id` e `situacao`. O formulário de entrada do autocadastro continua em `ContaDriver.Cadastro`. A validação do formato de placa nas duas APIs usa `Placa.PADRAO`, e `CadastroCompartilhado.criarVeiculo` normaliza o valor antes da gravação. Os indicadores de identidade e contatos são consultados separadamente da resposta de criação.

**Critério para extração futura.** Manter o componente dentro do monólito enquanto seus consumidores forem as frentes do FairGo. Quando outro software precisar dele, demonstrar o uso com dados fictícios, testes independentes e uma política do segundo produto. Documentar entradas, saídas, erros e dependências antes de decidir sobre distribuição como biblioteca. Credenciais, documentos reais e configurações de produção ficam fora do componente.

## Referências para as próximas frentes

- **Identidade e contatos do Driver.** Hoje a API expõe indicadores separados para nome, e-mail e celular. A conferência usada na decisão administrativa e a verificação de um canal são operações distintas. A emissão e entrega de recuperação dependem de um canal verificado. As decisões sobre métodos e provedores estão em [DA-02 e DA-03](pendencias/driver-admin.md).
- **Contratos e testes.** Ao alterar comportamento compartilhado, identificar os consumidores Admin e Driver, preservar titularidade, revisões e histórico e conferir o fluxo pelas respectivas APIs. Os [testes de integração e painel](../backend/tests/) e o [workflow](../.github/workflows/admin.yml) registram as verificações existentes.
- **Operação e dados.** Isolamento do conversor, retenção, rotação da chave, restauração e evolução do esquema são acompanhados em [operação e segurança](pendencias/operacao-seguranca.md). Ambientes, observabilidade, uso de WebSocket e seleção de veículo para corridas estão em [produto e arquitetura](pendencias/produto-arquitetura.md).

### Conferência visual

O registro de autoria (`AutoriaRegistro`) representa responsável e instante, sem dependência de documentos, papéis HTTP ou regras de mobilidade. `ConferenciaIdentidade` aplica a política específica do motorista e serializa a gravação com o mesmo bloqueio do cadastro usado na substituição documental. Os controladores de consulta compartilham a projeção SQL `identidade_motorista_atual`, que compara a última conferência com as versões atuais. A API administrativa recebe o parecer e fornece a auditoria. A API Driver apresenta apenas o indicador do titular.

### Entrega de SMS e e-mail

Para DA-02 e DA-03, a integração futura terá um contrato interno de entrega por canal. O fluxo de verificação ou recuperação passará uma referência única da mensagem, a finalidade, o destino definido pelo backend e o conteúdo a entregar. O adaptador do fornecedor traduzirá essa solicitação para a API externa e devolverá um resultado comum: aceito, recusado ou indeterminado. A seleção do adaptador ficará na configuração de infraestrutura. Assim, trocar o fornecedor de um canal preserva o cadastro, as regras de verificação e recuperação e os contratos HTTP do Driver.

| Responsabilidade | Onde ficará |
|---|---|
| Determinar o destino elegível, emitir e consumir o código ou token, aplicar expiração e limites | Serviço de verificação ou recuperação |
| Traduzir a mensagem, autenticar a chamada externa e interpretar a resposta do fornecedor | Adaptador de SMS ou e-mail |
| Decidir se uma falha admite nova tentativa usando a mesma referência e evitando envio duplicado | Coordenação da entrega, fora das regras de cadastro |

A aceitação pelo fornecedor indica apenas que ele recebeu a solicitação. A confirmação do contato continua exigindo a apresentação do código válido. A recuperação segue condicionada ao canal previamente verificado. Um resultado indeterminado exige conciliação antes de repetir o envio ou recorrer a outro fornecedor.

Com o provedor desativado, a solicitação de verificação retorna 503 e a recuperação mantém 202 uniforme sem envio. O modo de homologação INT-001.1 habilita e-mail exclusivamente para a lista autorizada. Códigos, tokens e destinos ficam fora dos logs.

### Recuperação de acesso

`TokenOpaco` concentra geração aleatória e resumo SHA-256 reutilizados em sessão e recuperação, com prefixos distintos. `RecuperacaoDriver` aplica a política de conta e e-mail verificado e coordena a troca de senha e a revogação das sessões na mesma transação. O login e a redefinição compartilham o codificador de senhas. O emissor devolve ao chamador interno uma referência de mensagem, o destino obtido do banco e o token em memória. A finalidade é recuperação e o canal preparado é e-mail. Esses dados serão a entrada da coordenação de entrega prevista acima. Nenhuma rota serializa esse objeto. O futuro coordenador precisará tratar falhas após a emissão e evitar que uma repetição envie um token já substituído.

### Controle de tentativas

`ControleTentativas` implementa reservas de janela fixa, limpeza limitada e devolução associada ao vencimento original em PostgreSQL. Não conhece perfis, sessões ou transporte HTTP. `TentativasDriver` compõe as cotas por operação, conta, origem e sistema para a API Driver. O controlador identifica a conexão e o titular e confirma a devolução das reservas pessoais na transação de abertura da sessão. A derivação da senha ocorre fora da transação de admissão. O orçamento global é compartilhado pelas instâncias e sua linha pode sofrer contenção; medir em carga antes da exposição pública.

### ARQ-802 — processamento e proteção documental

Antes da extração, Cofre recebia MultipartFile, interpretava tipos de mobilidade, recodificava JPEG e executava AES-GCM. PdfSeguro dependia do cofre para reconhecer a saída e lançava exceções HTTP. Agora o pacote `br.fairgo.documentos` opera sobre bytes. Admin e Driver continuam usando o mesmo serviço de gravação.

| Componente | Entrada e saída | Dependências, limites e erros |
|---|---|---|
| FormatoDocumento | Bytes → indicação de assinatura PDF | JDK. O prefixo identifica um candidato, cuja validade é conferida pelo conversor. As demais entradas passam pelo decodificador JPEG. |
| JpegSeguro | Bytes JPEG → nova imagem JPEG | ImageIO em memória. Entrada de até 4 MiB e até 8 milhões de pixels. Formato inválido ou excesso gera IOException. |
| PdfSeguro | Bytes PDF → PDF reconstruído com imagens | JDK e PDFBox. Processo separado via stdin/stdout. Até duas conversões por JVM, 15 s, heap de 160 MiB e memória direta de 16 MiB. Entrada e saída de até 4 MiB, 1–10 páginas, lado da caixa de até 14.400 pontos e renderização limitada a 1.800 pixels no maior lado. PDF cifrado ou inválido gera IOException. Ocupado e SaidaExcedida distinguem saturação e cópia visual grande. Em classes soltas executa o main diretamente e no JAR Spring Boot usa PropertiesLauncher. |
| CifraDocumental | Bytes e contexto autenticado → bytes cifrados, ou operação inversa | JCA, chave de 32 bytes, AES-GCM com nonce aleatório de 12 bytes no início do registro e tag de 128 bits. Falha de autenticação gera GeneralSecurityException. O chamador fornece o contexto exato nas duas operações. |
| Cofre (adaptador FAIRGO) | Upload, titular e tipo → formato e conteúdo protegido | Aplica a lista de tipos permitidos para PDF e converte os erros de documento, saída excessiva e saturação em HTTP 400, 413 e 503. Mantém AAD ASCII titular:tipo:formato e, para registros com formato nulo, titular:tipo. A leitura legada remove o marcador 1 quando presente, solicita reenvio do PDF bruto de desenvolvimento (422) e mantém os demais bytes. |

O teste de certificado de curso usa o núcleo sem cadastro, Spring ou banco. A regressão de compatibilidade lê um JPEG sintético produzido pelo Cofre do commit de01322 com uma chave exclusiva de teste. Gravação, titularidade, revisões e reabertura continuam no fluxo transacional descrito acima.

O processo do conversor herda as permissões do usuário do backend. Cotas por conta, isolamento no ambiente de destino, legibilidade, retenção, rotação de chave e restauração continuam no [registro operacional](pendencias/operacao-seguranca.md). A autenticidade do documento e o tratamento de assinaturas digitais seguem em [DA-05](pendencias/driver-admin.md).

## Catálogo e diagnóstico ARQ-803

Base analisada em 25/11/2026: `9efa32b95847de0cf0ee860ba2c7c7df3cca9dcc`. A [PR #19](https://github.com/guihlima96/FairGo/pull/19) integrou a ARQ-802. O núcleo documental está implementado e tem teste independente em contexto educacional. A ARQ-803 está em planejamento. O catálogo abaixo indica o grau de reutilização disponível hoje dentro do monólito.

| Componente | Reuso atual ou potencial | Dependência que delimita o uso |
|---|---|---|
| `br.fairgo.documentos` | `FormatoDocumento`, `JpegSeguro`, `PdfSeguro` e `CifraDocumental` já processam bytes ou operam com contexto autenticado fornecido pelo chamador. | JDK, ImageIO, JCA, PDFBox e subprocesso para PDF; o JAR usa o lançador do Spring Boot. Tipos aceitos, AAD histórico e tradução HTTP pertencem a `Cofre`. |
| `TokenOpaco` | Geração aleatória com prefixo e digest SHA-256 já compartilhados por autenticação e recuperação. | Apenas JDK. Prefixos, prazo, vínculo e finalidade pertencem aos consumidores. |
| `ResultadoCadastro`, `AutoriaRegistro`, `Placa` | Resultado de criação e autoria são dados simples; a validação de placa é compartilhada entre Admin e Driver. | Placa pertence a veículos. A decisão de identidade vincula nome, CNH e foto ao cadastro do motorista. |
| `br.fairgo.seguranca.ProvaCodigo` | Gera códigos de oito dígitos com SecureRandom, calcula HMAC-SHA256 e confere a prova com MessageDigest.isEqual. Pode ser usado, por exemplo, na retirada de reservas de uma biblioteca. | Apenas JDK. Recebe uma chave de 32 bytes. O chamador fornece titular, canal, desafio, destino e código. |
| `VerificacaoContato` | Usa o componente de prova nos dois canais do Driver. | Lê FAIRGO_CONTACT_KEY, controla disponibilidade, expiração, reenvio e tentativas, bloqueia contas, atualiza os indicadores e persiste desafios na mesma transação JDBC. |
| `ControleTentativas` | Reserva e devolução por chave e janela já estão separadas dos limites decididos por `TentativasDriver` e `PoliticaLogin`. | Spring JDBC e PostgreSQL: tabela `limites_driver`, relógio do banco, upsert, `RETURNING` e limpeza em lotes com `SKIP LOCKED`. |
| `RecuperacaoDriver` | O padrão reutilizável é emitir um segredo de uso único vinculado ao titular e destino atual, com expiração. | Usa `PasswordEncoder`, transação, perfil MOTORISTA, e-mail verificado, `recuperacoes_driver` e revogação das sessões do titular. |
| `ContaDriver`, `SegurancaDriver`, `Seguranca` | Há operações de sessão e trechos de integração Spring Security candidatos a organização interna. | Conta e sessão Driver, credencial administrativa e decisão de acesso têm formatos, titulares, permissões e persistência próprios. |
| `ObservacaoLogin`, `MetricasLogin` | Contagens e medidas agregadas podem orientar outros fluxos se surgir demanda. | Filtro Servlet específico de POST de sessão Driver; preservar categorias agregadas e ausência de identificadores nos registros. |

### Fluxos, duplicações e limites transacionais

- **Cadastro.** Admin e Driver repetem a normalização de nome e e-mail e a inserção em `usuarios`. O Admin escolhe o perfil. O autocadastro Driver valida CPF e celular brasileiro, gera o hash da senha e grava `usuarios` e `contas_driver` atomicamente. A normalização de e-mail é um candidato pequeno. Compartilhar a criação integral poderia deixar usuário sem conta ou atribuir perfil incorreto.
- **Autenticação.** `ContaDriver.entrar` reúne HTTP, interpretação do identificador, busca por e-mail/UUID, verificação da senha, reservas e emissão de sessão. Uma conta conhecida usa a mesma chave de cota nas duas formas de login. A senha é conferida antes da transação e seu hash é reconferido sob bloqueio antes de emitir a sessão. Esse limite protege a troca de senha concorrente.
- **Sessões e autorização.** Os filtros repetem leitura do Bearer, consulta do digest e criação do principal Spring. No Admin, o token hexadecimal identifica uma credencial administrativa com expiração e revogação. No Driver, o prefixo `drv_` e a tabela `sessoes_driver` identificam uma sessão de oito horas. Logout elimina apenas a sessão do titular; redefinição elimina todas as sessões dele. Manter cadeias e políticas separadas. Uma função de parsing só se justifica diante de manutenção duplicada real.
- **Contato.** `ContatoDriver` usa o titular autenticado. A emissão interna vincula HMAC ao titular, canal, desafio, destino e código. PostgreSQL controla expiração, reenvio, orçamento e consumo. A confirmação decrementa a tentativa e, no sucesso, atualiza o contato e elimina o desafio na mesma transação. A solicitação pública continua em 503 enquanto a entrega estiver desabilitada.
- **Recuperação.** O pedido público responde 202 após o controle por origem. A emissão interna só produz um envelope para e-mail verificado. A confirmação exige o vínculo com o destino atual e consome o token na transação que troca a senha e revoga sessões. A resposta pública e a disponibilidade do provedor são contratos distintos. Os mecanismos de recuperação e de contato têm segredos, provas e efeitos diferentes.
- **Tentativas.** O orçamento por origem começa antes da verificação da conta. As reservas de rajada/par, conta e sistema são obtidas em conjunto; o sucesso devolve apenas as próprias reservas de rajada, par e conta na janela original. Uma falha ou um sucesso concorrente não deve limpar as demais tentativas. A política de origem, os limiares e as métricas continuam sob responsabilidade do Driver.

### Escopo proposto e critérios de aprovação

| Entrega independente | Benefício e risco | Critério de aceite |
|---|---|---|
| **A — prioridade alta. Isolar a geração e a prova do desafio de contato.** Extrair apenas código Java puro para gerar o código e calcular/conferir a prova. Manter o canal, destino atual, relógio SQL, orçamentos e decisão de atualizar flags no fluxo existente. | Reuso concreto entre canais e teste independente do banco. Alterar ordem dos campos, separador, capitalização do canal ou codificação invalidaria desafios em andamento. | Vetor fixo compatível com a versão anterior, inclusive código com zero inicial. Variar titular, canal, desafio, destino e código individualmente. Usar comparação de prova em tempo constante. Preservar chave ausente, 503/400/204 e consumo único sob concorrência. |
| **B — prioridade média. Compartilhar normalização de e-mail no cadastro.** Substituir apenas o comportamento idêntico de Admin e Driver, mantendo validação HTTP e gravações próprias. | Evita divergência no valor persistido. Normalizar antes da validação pode alterar as entradas aceitas. | Mesmas respostas para entradas válidas, inválidas e duplicadas antes/depois, mesmo valor gravado, conflito 409 e rollback integral do autocadastro. Comparar os dois caminhos com a mesma entrada. |
| **C — prioridade média. Separar o caso de uso de login do controlador Driver.** Mover a orquestração como uma unidade; manter conversão HTTP na borda e consultas JDBC internas. | Reduz concentração de responsabilidades no controlador. Mover a fronteira transacional ou as devoluções pode emitir sessão após redefinição ou apagar falhas concorrentes. | Preservar 200/401/429, token e expiração, hash fictício, cota compartilhada entre e-mail/UUID, ordenação de reservas e teste concorrente entre login e troca de senha. |

A ARQ-803.1 implementa a proposta **A**. O formato persistido usa os cinco campos na ordem titular, canal, desafio, destino e código, unidos por LF e codificados em UTF-8. UUIDs usam a representação textual e o canal usa o nome exato do enum. O código é texto de largura oito. Preservar esses bytes e a chave permite confirmar desafios anteriores. Para novos consumidores, usar campos canônicos sem LF. A aplicação mantém os segredos fora das respostas e dos logs. **B** e **C** continuam pendentes. Cada entrega pode partir da main vigente por si só. Recuperação, filtros de papéis, armazenamento de cotas e integração com provedores permanecem fora do primeiro recorte. Não há necessidade demonstrada de biblioteca externa, novo esquema ou serviço geral de identidade.

### Contratos e persistência de referência

As rotas abaixo usam o contrato vigente. Os códigos indicam os comportamentos centrais de cada fluxo. O contrato completo e os casos de autorização estão na [Etapa 5](etapa-5-driver-admin.md).

| Operação | Contrato observável | Tabelas, projeções e regressões existentes |
|---|---|---|
| POST `/api/admin/usuarios` e `/api/driver/contas` | 201 com `id` e `situacao`; duplicidade retorna 409. O perfil e os campos de entrada dependem da frente. | `usuarios`, `contas_driver`, cotas em `limites_driver`. Cobertura em `test_validacao.py`, `test_driver.py` e `test_driver_documentos.py`. |
| POST `/api/driver/sessoes`, GET `/api/driver/me` e DELETE `/api/driver/sessoes/atual` | Login por e-mail ou UUID retorna 200 com token e expiração; credenciais inválidas retornam 401 e cota excedida, 429. Consulta restrita ao titular e logout 204. | `usuarios`, `contas_driver`, `sessoes_driver`, `limites_driver` e visão `identidade_motorista_atual`. A autenticação do Admin usa `credenciais_admin`. Ver `test_driver.py`, `MetricasLoginTest` e testes administrativos de autorização. |
| POST em `/api/driver/me/verificacoes/{canal}/solicitacoes` e `/confirmacao` sob o mesmo prefixo | A solicitação autenticada responde 503 enquanto a entrega está desabilitada. Na confirmação, desafio e código válidos retornam 204; tentativa inválida retorna 400. Preservar também o comportamento sem chave configurada. | `usuarios`, `contas_driver`, `desafios_contato_driver`. Ver `VerificacaoContatoTest` e `test_driver.py`. |
| POST `/api/driver/recuperacao` e `/api/driver/recuperacao/confirmacao` | Pedido válido dentro da cota recebe 202 uniforme sem envio. Confirmação válida recebe 204; token inválido recebe 400. A resposta pública nunca contém o segredo. | `usuarios`, `contas_driver`, `recuperacoes_driver`, `sessoes_driver` e `limites_driver`. Ver `RecuperacaoDriverTest` e `test_driver.py`. |

Para documentos e identidade, preservar os vínculos em `documentos_cadastro`, `decisoes_cadastro` e `conferencias_identidade`, a visão usada por Admin e Driver e a compatibilidade de leitura. As referências são `CofreCompatibilidadeTest`, `DocumentosTest`, `test_driver_documentos.py`, `test_validacao.py` e `test_painel.py`.

**Decisões pendentes.** A escolha e a contratação de provedores, a ativação de envio, a recuperação por perda de contato e o efeito das verificações na aprovação dependem de decisão de produto (DA-02 e DA-03). Os limites vigentes são a referência de compatibilidade; eventuais calibrações pertencem a OS-06. Os recortes B e C seguem sujeitos a autorização individual. A preparação documental ARQ-803.0 não aprova essas mudanças.

### Regressão e pendências

Usar PostgreSQL descartável nos testes JUnit de contato e recuperação. Preservar as suítes HTTP para conta legada, login por dois identificadores, redes compartilhadas, concorrência, expiração, logout, isolamento de papéis, reenvio e mudança de destino. Incluir as respostas de recuperação 202/204/400, rejeição do segundo consumo, revogação das sessões do titular e sobrevivência das sessões de outra conta. Na CI, conferir Maven verify, as três rodadas Driver, Admin, Selenium e integração Driver/Admin. Esses são critérios para mudanças futuras; o diagnóstico é estático.

Continuam abertas **OS-01** (cotas, abuso e isolamento operacional do conversor), **OS-02** (legibilidade e tempo com amostras autorizadas), **OS-03** (retenção, acesso e backups), **OS-04** (rotação, recifragem e restauração), **OS-05** (avaliação de antivírus) e **DA-05** (autenticidade e assinaturas digitais). O subprocesso herda as permissões do backend. Para autenticação, **OS-06** acompanha proxy, redes compartilhadas, calibração e contenção da cota global. [Operação e segurança](pendencias/operacao-seguranca.md) · [Driver e Admin](pendencias/driver-admin.md)

### Aplicativo FairGo Driver

O cliente Android reside em `apps/driver`. A entrada apresenta a marca e as rotas Entrar e Criar conta. Em `lib/core` ficam o tema, as rotas e a configuração do prefixo REST `/api/driver/`. As telas ficam em `features` e o símbolo visual em `shared`. A navegação funciona offline. A área Entrar usa DriverApi (dart:io) para criar sessão, consultar /me e revogar a sessão. Um canal Flutter guarda a credencial cifrada com AES-GCM, chave do Android Keystore e arquivo privado fora do backup. A origem da API acompanha o token para impedir seu uso em outro ambiente. A identificação do titular vem exclusivamente do servidor. O backend compartilhado continua responsável pelas regras e pela autorização. [Execução e teste por USB](../apps/driver/README.md)

## INT-001.1 — infraestrutura de notificações

O pacote br.fairgo.notificacoes define contratos independentes de e-mail e SMS. A configuração seleciona Brevo ou desativa o e-mail. A política de homologação exige lista explícita de destinos. EntregaDriver conecta os contratos às emissões transacionais existentes e chama o adaptador após o commit. O código e o token são gerados no backend. [Operação, limites e falhas](homologacao-email.md)

## Atualização após a PR #31 e ARQ-803.2

Na base 12b292c, o Driver Android cobre cadastro, sessão protegida, verificação de e-mail e recuperação. O painel Admin compartilha a persistência de usuários. Passenger possui representação cadastral, e seu aplicativo continua planejado.

| Componente | Contrato e limite de reutilização |
|---|---|
| EmailCadastro.normalizar | Recebe a String de e-mail já validada no cadastro e devolve strip() seguido de toLowerCase(Locale.ROOT). Usa apenas Java. CadastroAdmin e ContaDriver continuam responsáveis por validação HTTP, persistência e conflito. A extração não reescreve registros existentes. |
| documentos | FormatoDocumento, JpegSeguro, PdfSeguro e CifraDocumental processam conteúdo. Cofre mantém a política por tipo e o contexto autenticado do FAIRGO. |
| seguranca | ProvaCodigo gera e confere a prova. VerificacaoContato mantém titular, limites e consumo transacional. |
| notificacoes | Mensagem, Resultado e contratos de canal são reaproveitáveis. ConfiguracaoNotificacoes compõe infraestrutura, BrevoEmailAdapter traduz o envio e EntregaDriver coordena o uso na homologação. |
| Flutter | SensitiveField atende cadastro, login e recuperação. Máscara, tema e armazenamento protegido são candidatos a reuso com segundo consumidor. DriverApi, rotas, regras de senha e DTOs seguem específicos do Driver. |

O [estudo de identidade](identidade-conceitual.md) orienta decisões futuras. A separação do login Driver (`ARQ-803.3`) foi entregue após a PR #79; testes de arquitetura e o estudo de migrações versionadas com Flyway permanecem independentes aguardando autorização específica.

## REG-001.2 — Elegibilidade veicular

No catálogo do domínio de mobilidade, `ElegibilidadeVeicular` recebe portas, presença de ar-condicionado e ano de fabricação. O método `elegivel` recebe o ano civil de referência e o limite municipal consultado, que pode estar ausente. Retorna verdadeiro para veículos com pelo menos quatro portas, ar-condicionado e idade entre zero e o menor dos limites geral (11) e municipal, inclusive. O componente Java pode ser chamado sem Spring, HTTP, JDBC ou relógio do sistema.

Na decisão de aprovação, `ValidacaoAdmin` obtém o ano em America/Sao_Paulo e consulta dados_veiculo e limites_municipais pela chave IBGE. Dados técnicos ausentes ou município sem parâmetro impedem a aprovação. A decisão continua sujeita à conferência documental e ao bloqueio do cadastro. O Driver consulta os estados aprovados e mantém autorizadoParaCorridas falso. Os [critérios municipais em estudo](compliance/reg-001-1-elegibilidade-municipal.md) dependem de decisões posteriores.

## REG-001.3 — Consulta temporal reutilizável

O catálogo territorial e politicas_aplicaveis(data) permitem consultar versões por território e requisito. A decisão Admin continua consumindo o parâmetro legado com ElegibilidadeVeicular. Aprovação, histórico cadastral e situação Driver mantêm o fluxo da REG-001.2. [Modelo, privilégios e rollback](compliance/reg-001-1-elegibilidade-municipal.md#reg-0013--catálogo-territorial-em-preparação).

### Catálogo de componentes do cliente Driver — veículos

DriverApi compartilha o transporte autenticado entre objetos e listas JSON. Vehicle e VehicleData traduzem o contrato de veículos e conservam ano e portas como inteiros, ar-condicionado como booleano e município como texto de sete dígitos. A máscara compartilhada em lib/shared/input_mask.dart preserva a seleção durante a edição de CPF, telefone e placa. A área de veículos vive na árvore da sessão e perde seu estado em memória quando ela termina.

## DOC-001.1 — Leitura experimental de CRLV-e

O processamento compartilhado ProcessoPdf mantém duas vagas entre leitura e rasterização, prazo de 15 segundos, heap de 160 MiB, 16 MiB de memória direta, pipes limitados a 4 MiB e descarte do stderr do filho. TextoPdf usa PDFBox 3.0.8 e retorna trechos posicionados apenas dentro do trabalhador, com limite de páginas, dimensões e texto. CrlvDigital interpreta o original antes de qualquer rasterização. O cadastro continua enviando o PDF diretamente para sanitização e cifra no Cofre. A prova de conceito só possui entrada Java interna.

Referências oficiais: [Deliberação 180/2019](https://www.gov.br/transportes/pt-br/assuntos/transito/conteudo-contran/deliberacoes/deliberacao1802019.pdf) e [Resolução 793/2020, anexo](https://www.gov.br/transportes/pt-br/assuntos/transito/conteudo-contran/resolucoes/resolucao793-2020.pdf). Distinguir placa atual de placa anterior/UF e local de expedição de território de operação. Formas impressas, cópias digitalizadas e variações de rótulo, posição, colunas e cabeçalho precisam de avaliação em amostras autorizadas.

A saída discrimina documento ilegível, não reconhecido, sem texto ou reconhecido. No último caso cada campo tem estado e valor textual ou inteiro. RENAVAM e chassi são identificadores textuais. A leitura procura rótulos completos na linha ou valor imediatamente abaixo com alinhamento horizontal na mesma página. Dois candidatos produzem ambiguidade. O reconhecimento de cabeçalho e a validação sintática não comprovam autenticidade ou validade do licenciamento. Textos livres e associação geométrica exigem revisão humana. Não há finalidade aprovada para extrair nome e CPF/CNPJ do proprietário. A lista de campos exclui esses dados; os trechos transitórios são descartados no encerramento do subprocesso. Portas, ar-condicionado e município de operação não são deduzidos.

### Evolução sujeita a aprovação

Avaliar OCR local com Tesseract para documentos sem camada textual, após medir consumo e qualidade. Validar assinatura requer verificar o original e cadeia de confiança. VIO/QR e consulta SENATRAN/SERPRO exigem autorização, finalidade, análise de privacidade e acesso oficial. Para preservar evidência, estudar original cifrado separado da cópia sanitizada, retenção e acesso auditado. Eventual persistência deve vincular revisão do CRLV, versão do extrator, estado por campo, valor proposto e confirmação/correção pelo motorista. A seleção de dados do proprietário dependerá de finalidade e autorização específicas.

O subprocesso herda permissões do sistema operacional. Antes de uso público, exigir sandbox com usuário restrito, bloqueio de rede e escrita, cotas de CPU/memória e testes adversariais. O protótipo não segue links, abre anexos ou invoca ações do PDF. Usar somente documentos fictícios nesta etapa.

## DOC-001.2 — CRLV-e em homologação interna

A funcionalidade permanece desativada por padrão e sinaliza disponibilidade nas consultas de veículos por `X-FairGo-Crlv-Assistido`, ocultando o seletor no Flutter quando inativa sem afetar o cadastro manual. Quando habilitada em loopback, o seletor SAF entrega os bytes em memória via `MethodChannel` e o `DriverApi` aplica prazo documental próprio (45 segundos, separado dos 20 segundos das APIs convencionais, contemplando transmissão, reextração, sanitização visual e persistência sem repetir uploads automaticamente, preservados os limites de 15 segundos por subprocesso e a reconciliação após falha incerta). A prévia emite uma prova HMAC vinculada ao titular e ao conteúdo com chave efêmera por processo. Na confirmação assistida (`PUT /api/driver/veiculos/{id}/crlv` com `X-FairGo-Analise` e `X-FairGo-Revisao`), o backend confere a titularidade do veículo antes de validar a prova e de reextrair o PDF, evitando processamento e exposição de veículos de terceiros; após a sanitização no Cofre, valida sob bloqueio transacional (`FOR UPDATE`) titularidade, ficha técnica salva, placa, ano identificado e revisão anterior antes de substituir a revisão cifrada. No Flutter, alterações técnicas não salvas bloqueiam a confirmação do anexo até o salvamento e conferência. Reinício ou troca de instância exige nova análise. Não há nova tabela nem histórico persistente de extração: a rota manual legada (`PUT /api/driver/veiculos/{id}/crlv` sem `X-FairGo-Analise`) grava diretamente a cópia sanitizada no Cofre sem extração, de modo que nem todo anexo persistido em `documentos_cadastro` passou pelo extrator.

## Runtime Java 25, governança e consolidação `AUD-001.0`

A consolidação completa da auditoria técnica das PRs #1 a #41 e os oito grupos de trabalho corretivo estão registrados em [AUD-001.0](auditoria/AUD-001.0.md).

### Coexistência JDK 25 (backend) e JDK 17 (Android)

- **Backend (`backend/`):** a partir da PR #41 (`0b8465c`), o artefato Maven e o workflow `admin.yml` executam em **JDK 25** sobre Spring Boot `3.5.7`.
- **Aplicativo Android (`apps/driver/`):** o Android Gradle Plugin e o `build.gradle.kts` (`JavaVersion.VERSION_17`), assim como o workflow `driver-flutter.yml`, permanecem em **JDK 17**.
- **Operação local:** em estações de desenvolvimento (especialmente com 6 GB de RAM), manter instalações separadas e direcionar `JAVA_HOME` conforme o comando executado (JDK 25 para `mvn -f backend/pom.xml ...` e JDK 17 / `org.gradle.java.home` para `flutter build` / `flutter run`), evitando manter daemons simultâneos desnecessários.

### Compatibilidade de futuras ferramentas de testes com Java 25

O Spring Boot `3.5.7` precede o suporte universal a bytecode **Java 25 (classfile version 69)** em versões anteriores de bibliotecas de instrumentação. Antes de adicionar `spring-boot-starter-test`, agentes de cobertura (JaCoCo) ou bibliotecas de mock baseadas em ByteBuddy/ASM (`TST-01`, `TST-02`, `GOV-02`):

1. Exigir versões explicitamente compatíveis com classfile 69 e validá-las no runner Temurin 25 do CI.
2. Preferir testes `MockMvc` com colaboradores explícitos/fakes leves em vez de agentes de instrumentação invasivos quando houver restrição de runtime.

### Estado das extrações `ARQ-803` e reuso por Passenger e FairGo Recharge

- **Estado da `ARQ-803`:** a proposta **A** (`ProvaCodigo`) foi entregue na PR #23, a proposta **B** (`EmailCadastro.normalizar`) na PR #32, a proposta **C (`ARQ-803.3`)** na PR #80 (`ConfiguracaoSenhas`, `VerificadorCredencial`, `CabecalhoAutorizacao` e `AutenticacaoDriver`) e a **`ARQ-803.4`** (desacoplamento `ProcessoPdf`/`PdfSeguro` e validação estrutural compartilhada em `ValidadorPdf`, resolvendo `ACP-05` e `DUP-02`); permanecem pendentes a organização interna dos demais subpacotes de `br.fairgo` (`ACP-01`) e a extração `ARQ-803.5` (`DUP-03`).
- **Diretrizes para `FairGo Passenger` e `FairGo Recharge`:** preservar o **monólito modular** e os princípios **SOLID, DRY, KISS e YAGNI**. Compartilhar apenas mecanismos transversais comprovados (núcleo documental, prova criptográfica de código, adaptadores de notificação, janelas de cotas, filtro parametrizado de token opaco, armazenamento seguro Android e tokens do Design System `UI-001.1`), mantendo isoladas as políticas específicas de habilitação veicular do Driver, de identificação/biometria do Passenger e de controlador/finalidades financeiras do Recharge ([estudo de identidade](identidade-conceitual.md)).

### Governança recomendada do repositório

Conforme detalhado em `GOV-01` e `GOV-04` ([AUD-001.0](auditoria/AUD-001.0.md)):

1. **Papéis de governança técnica:** **Gemini 4 Carbon** atua na auditoria técnica independente, **ChatGPT** no planejamento e revisão técnica, **Antigravity** na implementação e o **responsável FAIRGO** nas autorizações e merges (preservados o arquivo `CLAUDE.md` e as referências históricas anteriores).
2. **Proteção da `main`, revisão formal e branches:** adotar revisão formal registrada nas Pull Requests, padronização estrita de commits em **Conventional Commits**, limpeza controlada das branches remotas já integradas mediante confirmação do responsável e regras de proteção na branch `main`.
3. **Checks obrigatórios e filtros `paths:` no CI:** o workflow `admin.yml` não possui filtro `paths:` e executa em toda PR, enquanto `driver-flutter.yml` restringe o disparo a caminhos específicos (`apps/driver/**` e controladores selecionados). Exigir diretamente um job condicionado por `paths:` como *required status check* travaria PRs de escopo exclusivamente backend ou documental em espera permanente; portanto, na futura PR de governança do CI (Grupo 6), adotar um job agregador/gate sempre executado (com detecção interna de caminhos que conclui com sucesso quando o build Flutter não for aplicável) ou manter como obrigatórios apenas os checks universais até esse gate existir. Nenhuma alteração em workflows ou configurações do GitHub é realizada nesta etapa documental.
4. **Configuração de IDE:** tratar em PR corretiva dedicada a remoção do arquivo `.vscode/settings.json` versionado pela PR #41 e a expansão do `.gitignore` na raiz.

SEC-001.1: DerivacaoLimitada decora o único PasswordEncoder Spring em memória e compartilha vagas entre encode e matches. Cadastro deriva antes da escrita. Login conserva hash fictício, reservas e a reconferência do hash sob bloqueio. Recuperação verifica previamente token e vínculo, deriva fora da transação e reconfere titular, destino, validade e verificação sob bloqueio; consumo, alteração da senha e revogação são atômicos.

SEC-001.2: TentativasContato aplica políticas independentes de emissão e confirmação sobre ControleTentativas. A transação curta reserva origem e sistema no PostgreSQL, e termina antes de bloquear a conta ou entregar e-mail. Validação e desserialização em ContaDriver e ContatoDriver compartilham ErrosEntradaDriver, limitado a esses controladores e a duas exceções de entrada. Erros 400 de binding têm corpo vazio. Cotas do desafio por titular/canal, prova HMAC e autenticação permanecem no fluxo existente.

SEC-001.3 (VUL-04):
- **Uploads manuais (`TentativasUpload`, `PoliticaUploadManual`):** `CadastroVeiculoDriver` reserva cota compartilhada por titular (`upload-manual:<UUID>`, padrão 20 em 900 s) via `ControleTentativas` antes da verificação de titularidade, da sanitização e da transação. O limite é independente da cota própria do CRLV-e assistido (`AnaliseCrlvDriver`). A recepção multipart em memória (até 5 MB por requisição / 4 MB por arquivo) ocorre antes da cota no servlet container, portanto o limite contém processamento documental e histórico, mas não impede todo abuso de rede ou memória.
- **Sessões simultâneas Driver (`LimiteSessoes`, `PoliticaSessao`):** `ContaDriver.entrar` grava a expiração com `clock_timestamp()` e chama `LimiteSessoes.aparar` dentro da mesma transação que bloqueia `contas_driver FOR UPDATE`. Mantém a sessão recém-emitida e as `maximo - 1` (padrão 3) demais de maior `expira_em`, com desempate determinístico por `expira_em DESC, digest DESC`, sem nova coluna no esquema. Reaproveitável por Passenger/Recharge sobre a mesma tabela de sessões ou equivalente.
- **Autenticação Admin (`TentativasAdmin`, `PoliticaAdminTentativas`):** `Seguranca` aplica reserva prévia por endereço efetivo da conexão (`req.getRemoteAddr()`, ignorando cabeçalhos encaminhados) exclusivamente em `/api/admin/**`, antes da consulta a `credenciais_admin`. Padrão: 20 tentativas em 300 s. Requisições com credencial válida devolvem sua reserva na janela original; tokens ausentes, malformados, expirados ou revogados mantêm o consumo e respondem 401 uniforme; o esgotamento responde 429 sem consultar o banco e sem afetar `/admin/index.html`, `/admin/painel.js` ou `/api/driver/**`. Em múltiplas instâncias, todas as cotas no PostgreSQL são compartilhadas; atrás de proxy sem encaminhamento confiável, administradores em rede compartilhada podem sofrer bloqueio temporário até o fim da janela.

MAP-001.1 (estudo e PoC isolada): o [estudo técnico cartográfico](estudo-cartografia-maplibre.md) compara Leaflet (`MAP-001.0`), MapLibre GL JS e MapLibre Native, avalia os pacotes Flutter `maplibre` e `maplibre_gl` (incompatíveis com JDK 17 por exigirem JDK 21) e registra a PoC isolada com `org.maplibre.gl:android-sdk:11.11.0` via `PlatformView` (`DriverMapLibrePoc.java`, ativado apenas com `FAIRGO_MAP_POC=maplibre`), preservando o Leaflet padrão, sem alterar a stack principal nem implementar OSRM ou corridas.

## ARQ-803.0.1 — Reavaliação arquitetural (base `69764dd`, pós-PR #57)

A reavaliação completa das PRs #37 a #57, reconciliação dos 37 achados da [`AUD-001.0`](auditoria/AUD-001.0.md) (+ 3 novos achados `NOV-01`–`NOV-03`), catálogo atualizado de reutilização, revisão de acoplamentos no backend/Flutter, fronteiras do **MapLibre Native** (`MAP-001.2`), preparativos para tempo real/OSRM/despacho e roadmap incremental estão consolidados em [ARQ-803.0.1](arq-803-0-1-reavaliacao.md).

## Navegação autenticada do Driver (ARQ-FLT-001.1)

A rota Entrar monta DriverSession, que restaura a credencial com SessionStore, consulta o perfil via DriverApi e controla expiração, retomada e encerramento. LoginPage apresenta o formulário e descarta seus controladores. A geração da sessão invalida consultas de identificação em andamento quando ocorre expiração, logout ou descarte.

Após identificação, a aprovação recebida da API abre a Central. Os demais motoristas veem Minha conta. Veículos conserva a origem (Central ou Minha conta). Ao voltar de Documentos, o aplicativo consulta novamente o perfil antes de permitir acesso à Central. Um HTTP 401 comunicado por uma tela autenticada encerra a sessão correspondente.

## SEC-002.0 — Sessão persistente Driver

A sessão representa um login em um dispositivo. A credencial de acesso autoriza chamadas à API. A credencial de renovação permite trocar o par de credenciais da mesma sessão. A disponibilidade para corridas é independente dos três conceitos.

O login em ContaDriver continua responsável pela prova de senha, cotas e reconferência do hash sob bloqueio da conta. SessoesDriver emite a sessão na mesma transação. RenovacaoSessaoDriver recebe a renovação e aplica cotas. A separação permite extrair futuramente a orquestração de login (ARQ-803.3) preservando esse limite transacional.

O login convencional conserva o JSON e as oito horas da versão instalada. O protocolo optativo usa o cabeçalho FairGo-Sessao com valor rotativa no mesmo POST /api/driver/sessoes. A resposta acrescenta renovacao e renovacaoExpiraEm a token e expiraEm. POST /api/driver/sessoes/renovacao recebe Authorization com esquema Refresh e a credencial de renovação; devolve 200 com o novo par. Acesso às rotas protegidas continua usando Bearer. Respostas de segurança usam 401 para credencial inválida e 429 por cota. Uma solicitação do protocolo rotativo com prazos desativados recebe 503.

A migração aditiva em driver.sql conserva sessoes_driver como tabela pai. Sessões novas do protocolo rotativo têm uma chave opaca interna cujo valor original é descartado. A tabela renovacoes_driver guarda SHA-256 de segredos aleatórios de 256 bits, vencimentos e indicador de versão atual. O índice parcial permite um único par ativo por sessão. O filtro verifica o digest de acesso vigente e seus prazos a cada requisição. A coluna expira_em do pai preserva a ordenação original usada para a cota de dispositivos. A validade do acesso rotativo vem da linha filha. Logout, recuperação e remoção por limite de dispositivos excluem o pai e todas as versões em cascata.

Login, rotação e revogação serializam pela conta no PostgreSQL. Uma rotação gera um novo acesso e uma nova renovação, invalida o par anterior e conserva a posição entre dispositivos. A apresentação posterior de uma renovação consumida revoga a família inteira. Em concorrência, uma chamada pode receber 200 e a outra 401; depois de ambas terminarem, o par retornado também está revogado. Para a integração futura, coordenar uma única renovação por dispositivo, gravar o par de forma atômica no armazenamento protegido e exigir novo login quando o resultado for desconhecido. Resposta perdida não dá direito a recuperar o par por repetição. Uma família órfã pode ser removida pela cota de dispositivos ou pela redefinição de senha.

Implantação: aplicar o SQL aditivo e atualizar todas as instâncias com o protocolo desativado. Confirmar privilégios de leitura e escrita na tabela filha. Só habilitar depois da aprovação dos prazos e de uma versão de cliente preparada. Na reversão após uso real, desativar novas emissões/renovações, revogar controladamente as famílias rotativas e manter sessões legadas e estrutura aditiva. Instâncias antigas não devem coexistir com emissão rotativa habilitada.

### Decisões para o responsável e a auditoria Gemini 4 Carbon

- Padrão de entrega: fairgo.sessao.acesso-segundos=0 e fairgo.sessao.renovacao-dias=0. Os dois valores positivos habilitam o protocolo. Proposta para avaliação: acesso de 15 minutos e renovação por 30 dias desde a última rotação. Uso continuado permite renovações sucessivas sem prazo absoluto da sessão. Nenhum prazo representa jornada.
- Avaliar rejeição estrita após resposta perdida e impacto de um novo login. Preservar a impossibilidade de recuperar uma credencial já entregue usando a anterior.
- Calibrar 120 pedidos por origem e 6.000 globais a cada 15 minutos em PostgreSQL. As cotas consideram a origem da conexão. Dimensionar redes compartilhadas, contenção e crescimento da tabela histórica. Planejar expurgo periódico das famílias vencidas; hoje há limpeza no login da conta e exclusão em cascata na revogação.
- Auditar concorrência, filtros, privacidade dos registros de infraestrutura e restauração de backup. Restaurar um backup pode reintroduzir credenciais revogadas; prever revogação das sessões restauradas no procedimento operacional.

## SEC-002.0.1 — Correções do núcleo de autenticação persistente

- **Separação temporal e migração (`AUD71-01`):** `sessoes_driver` separa `emitida_em` (imutável), `ultima_atividade_em` (atualizada na rotação) e `expira_em` (validade legada de 8 horas). A migração aditiva preenche retroativamente sessões preexistentes via `expira_em - interval '8 hours'` para preservar a ordem cronológica original e executa de forma idempotente em reinicializações. `LimiteSessoes.aparar` ordena por `emitida_em DESC, digest DESC`.
- **Consequências do critério de revogação (emissão vs última atividade):** manter o critério por emissão (`emitida_em`) preserva comportamento previsível (FIFO de logins) e impede que renovações automáticas em segundo plano expulsem outros dispositivos recentemente autenticados, mas pode desconectar um aparelho em uso contínuo antigo caso o motorista abra três novos logins. A eventual troca para critério por última atividade (`ultima_atividade_em`, LRU) exigirá aprovação expressa do responsável.
- **Cabeçalhos e ausência de fallback (`AUD71-03`):** `ContaDriver.entrar` aceita `FairGo-Sessao` ausente (legado) ou único com valor exato `rotativa` (HTTP 400 para inválido/duplicado; HTTP 503 antes da derivação PBKDF2 se desativado). `ContaDriver.sair` valida defensivamente cabeçalho `Authorization` único no formato `Bearer drv_[0-9a-f]{64}` e titular válido (HTTP 401 caso contrário). `RenovacaoSessaoDriver` exige cabeçalho `Authorization` único no esquema `Refresh`.
- **Limites dos prazos técnicos (`AUD71-07`):** quando habilitado, `SessoesDriver` exige `fairgo.sessao.acesso-segundos` entre 60 e 86.400, `fairgo.sessao.renovacao-dias` entre 1 e 365 e `acesso-segundos <= renovacao-dias * 86400`, falhando na inicialização para evitar fallback silencioso.
- **Pendências registradas para pré-ativação pública:**
  - `AUD71-02`: crescimento do histórico em `sessoes_driver` / `renovacoes_driver` e necessidade de expurgo periódico automatizado das famílias vencidas (além de revogação após restauração de backup).
  - `AUD71-04`: contenção e calibração de cotas de renovação (`120/15min` por origem e `6.000/15min` global) em redes compartilhadas (NAT/proxy) e chave global.
  - `AUD71-05`: filtro de autenticação (`SegurancaDriver`) e consistência temporal entre `now()`, `clock_timestamp()` e validação de prazos no filtro.

## SEC-002.0.2 — Retenção e expurgo seguro de sessões (`AUD71-02`)

- **Política de retenção:**
  - *Sessões legadas vencidas* (`expira_em <= clock_timestamp()` sem linhas em `renovacoes_driver`) e *famílias rotativas vencidas* (sem linha `atual=true` com `renovacao_ate > clock_timestamp()`) são removidas de `sessoes_driver`, acionando `ON DELETE CASCADE` em `renovacoes_driver`.
  - *Famílias rotativas ativas* e *todas as suas credenciais consumidas (`atual=false`)* são preservadas integralmente enquanto a família permanecer válida, garantindo a detecção de reutilização.
  - *Sessões revogadas* (logout, recuperação, limite de dispositivos ou reutilização) já são removidas imediatamente em cascata.
- **Execução segura e índices (`ExpurgoSessoesDriver`):** consulta índices específicos (`sessoes_driver_expira` e índice parcial `renovacoes_driver_expira`) para selecionar contas candidatas, adquire o bloqueio da conta (`contas_driver FOR UPDATE SKIP LOCKED`) antes de qualquer operação sobre suas sessões e revalida a elegibilidade sob esse bloqueio antes de excluir em cascata. A ativação automática permanece desativada por padrão (`fairgo.sessao.expurgo.habilitado=false`), condicionada à aprovação da política de expurgo; quando habilitada, processa lotes limitados (`lote=200`, `intervalo-segundos=300`, até 50 lotes por ciclo) sem conflitos entre múltiplas réplicas.
- **Crescimento residual e estratégia futura:** famílias continuamente renovadas sem logout ou troca de dispositivo mantêm seus registros consumidos (`atual=false`) em `renovacoes_driver` enquanto ativas (~96 linhas/dia por motorista com 3 dispositivos e rotação a cada 15 min por 8 h/dia; ~960.000 linhas/dia para 10.000 motoristas ativos contínuos). Nenhuma versão `atual=false` de família ativa é excluída para preservar a detecção de reutilização; como evolução futura, avaliar teto absoluto de vida da família ou política específica de arquivamento após aprovação.
- **Observabilidade:** `MetricasExpurgoSessoes` (`br.fairgo:type=ExpurgoSessoesDriver`) expõe contadores agregados (`Execucoes`, `Falhas`, `SessoesRemovidas`, `UltimoLoteRemovido`, `NanosExecucao`), sem tokens ou digests.
- **Restauração de backup:** após restaurar um backup de produção, executar revogação controlada das sessões ativas (`DELETE FROM sessoes_driver;` antes de reabrir o tráfego) para impedir reintrodução de tokens já revogados ou consumidos.

## SEC-002.0.3 — Robustez das cotas e consistência da autenticação (`AUD71-04`, `AUD71-05`, `INC-05`)

- **Cotas de renovação (`PoliticaRenovacao`, `RenovacaoSessaoDriver`):** parâmetros configuráveis `fairgo.sessao.renovacao.origem=120`, `global=6000`, `segundos=900` (mantidos os valores iniciais até aprovação de calibração em carga). A ordem de execução verifica primeiro a disponibilidade do protocolo (`503` sem consumir cotas), depois reserva por origem (`req.getRemoteAddr()`, executando `limparExpirados()` uma única vez), valida cabeçalho `Authorization` único (`Refresh rfr_...`, `401` sem consumir cota global) e só então reserva `renovacao-global`, protegendo o teto global contra requisições malformadas ou protocolo desativado.
- **Filtro e consistência temporal (`SegurancaDriver`, `SessoesDriver`):** o filtro Driver rejeita cabeçalhos `Authorization` duplicados/ambíguos, calcula `TokenOpaco.hash` uma única vez e padroniza `clock_timestamp()` tanto na autenticação quanto na limpeza inicial de `SessoesDriver.emitir`, alinhado ao restante do núcleo de sessões (`INC-05`). A consulta `UNION ALL` possui suporte pelos índices existentes (`sessoes_driver_pkey` e `renovacoes_driver_acesso_key`); o `EXPLAIN` com `enable_seqscan = off` em base de teste demonstra a disponibilidade desses índices, não necessariamente a escolha natural do otimizador em tabelas pequenas.
- **Risco residual de cota global (`REV76-04` / `AUD71-04`):** embora tentativas malformadas e protocolo desativado não consumam `renovacao-global`, múltiplas origens distribuídas enviando tokens `Refresh rfr_<64 hex>` sintaticamente válidos porém inexistentes ainda consomem a chave global compartilhada antes do retorno `401`. Mitigações futuras (calibração em `OS-06`, bloqueio na borda/WAF ou cota adicional) ficam condicionadas à aprovação operacional.

## SEC-003.0 — Autenticação administrativa e segurança do navegador (`VUL-03`)

- **Contas e sessões separadas (`admin_auth.sql`, `ContaAdminProvisionamento`, `CliAdmin`):** `contas_admin` mantém identificador estável (preservando a autoria histórica em `decisoes_cadastro` e `conferencias_identidade`), nome, e-mail normalizado único, hash PBKDF2-HMAC-SHA256 (reutilizando `PasswordEncoder` / `DerivacaoLimitada`) e estado `ativo`. Não há cadastro público nem senhas padrão; criação, redefinição de senha e ativação/desativação ocorrem via CLI local segura (`--fairgo.admin.cli=...`), revogando sessões na troca de senha ou desativação.
- **Autenticação, sessão e cotas (`AutenticacaoAdmin`, `TentativasLoginAdmin`, `PoliticaLoginAdmin`):** `POST /api/admin/auth/login` aplica hash fictício para contas inexistentes/desativadas, mensagens `401` uniformes, cotas por origem (`30/15min`), par (`5/15min`), conta (`10/15min`) e global (`300/min`) via `ControleTentativas`, e emite sessão opaca `adm_<64 hex>` (`TokenOpaco`) com validade de 8 horas em cookie `FAIRGO_ADMIN_SESSAO` (`HttpOnly`, `SameSite=Lax`, `Path=/api/admin`, `Secure` em HTTPS) vinculada a um identificador de contexto não secreto (`sessoes_admin.contexto`, validado via `X-FairGo-Admin-Contexto` nas operações administrativas e no logout). `GET /api/admin/auth/sessao` restaura a sessão no navegador e `POST /api/admin/auth/logout` revoga a sessão no banco e limpa o cookie.
- **Transição e segurança do navegador (`Seguranca`, `VUL-03`):** `credenciais_admin` permanece desabilitada por padrão (`fairgo.admin.token-legado.habilitado=false`) e bloqueada na inicialização se `fairgo.producao=true` (`REV79-05`), forçando `Secure=true` nos cookies em produção. A cadeia administrativa aplica proteção CSRF (`CookieCsrfTokenRepository` + `X-XSRF-TOKEN`), `Content-Security-Policy` restritiva (`default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob:; connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'`), `Referrer-Policy: no-referrer`, `X-Frame-Options: DENY` e `X-Content-Type-Options: nosniff`. Permissões granulares (RBAC) e MFA permanecem como evoluções futuras fora deste escopo.
- **Gestão e expurgo de sessões (`REV79-04`):** `ExpurgoSessoesAdmin` e `PoliticaExpurgoSessoesAdmin` replicam a estratégia em lotes de `ExpurgoSessoesDriver` (padrão desativado `fairgo.admin.sessao.expurgo.habilitado=false`, lote 200, bloqueio `contas_admin FOR UPDATE SKIP LOCKED`), removendo apenas sessões com `expira_em <= clock_timestamp()`. Para limite de sessões simultâneas por administrador, avalia-se reutilizar o padrão `LimiteSessoes` (`criada_em DESC, digest DESC`) com teto configurável (proposta inicial de 2–3 sessões por conta), aguardando decisão operacional explícita antes de impor limite definitivo.
- **Proposta de política de senhas (`REV79-06`):** avalia-se elevar o mínimo administrativo para **15 caracteres** permitindo **frases-senha** (com espaços internos normalizados ou preservados em UTF-8), totalmente compatível com `Pbkdf2PasswordEncoder` (limite atual de entrada em `AutenticacaoAdmin` de até 128 caracteres) e `ContaAdminProvisionamento`. A alteração do requisito atual (8–64 caracteres sem espaços) aguarda aprovação formal antes de ser aplicada.

## ARQ-803.3 — Modularização e reutilização do núcleo de autenticação (`GOV-05`)

- **Núcleo compartilhado (`br.fairgo.seguranca`, `TokenOpaco`):**
  - `ConfiguracaoSenhas` desacopla o `@Bean PasswordEncoder` (`DerivacaoLimitada` + PBKDF2-HMAC-SHA256) de `SegurancaDriver`, permitindo injeção uniforme em Driver, Admin e no modo não-servlet do `CliAdmin`.
  - `VerificadorCredencial` centraliza o `hashFicticio` e a verificação constante contra hash ausente/inativo, eliminando duplicação entre `ContaDriver` e `AutenticacaoAdmin`.
  - `CabecalhoAutorizacao.extrair(req, esquema, padraoToken)` unifica a leitura defensiva de cabeçalho `Authorization` único na borda Servlet (rejeitando cabeçalhos ausentes, malformados ou duplicados), preservando `TokenOpaco` apenas com geração aleatória e digest SHA-256 em JDK puro (independente de Servlet). O mesmo parser endurece a autenticação administrativa legada (`Seguranca.autenticarPorTokenLegado`), que passa a rejeitar múltiplos cabeçalhos `Authorization` em vez de ler apenas o primeiro (`REV80-02`).
- **Separação de responsabilidades (`AutenticacaoDriver`):** o caso de uso de login e encerramento de sessão foi extraído de `ContaDriver` para o serviço `AutenticacaoDriver`, mantendo em `ContaDriver` apenas o transporte HTTP (`FairGo-Sessao`, `Authorization`, DTOs e códigos REST) e preservando integralmente as cotas, a reconferência de `senha_hash` sob `FOR UPDATE` e a emissão transacional em `SessoesDriver`.
- **Isolamento de contextos e reuso futuro (Passenger e FairGo Recharge):** Driver (Bearer `drv_` + rotação `rfr_`) e Admin (cookie `FAIRGO_ADMIN_SESSAO`, CSRF, CSP, `X-FairGo-Admin-Contexto` e `CliAdmin`) mantêm cadeias de filtros, tabelas e políticas isoladas. Futuros módulos **Passenger** e **FairGo Recharge** poderão reutilizar diretamente `ConfiguracaoSenhas`, `VerificadorCredencial`, `TokenOpaco` e `ControleTentativas`, mantendo seus próprios controladores, tabelas de contas/sessões e políticas de autorização sem criar abstrações nem esquemas antecipados.

## ARQ-803.4 — Modularização e reutilização do núcleo documental (`ACP-05`, `DUP-02`)

- **Eliminação da dependência circular (`ACP-05`):** `ProcessoPdf` não referencia mais `PdfSeguro`. As exceções `Ocupado` e `SaidaExcedida` foram movidas para `ProcessoPdf` (`ProcessoPdf.Ocupado`, `ProcessoPdf.SaidaExcedida`), e a detecção de empacotamento `BOOT-INF/` usa `ProcessoPdf.class`. Consumidores (`Cofre`, `AnaliseCrlvDriver` e testes) foram atualizados mantendo os códigos HTTP (`503`, `413`, `429`, `504`, `400`).
- **Validação estrutural compartilhada (`DUP-02`):** `ValidadorPdf.carregarValidado(byte[])` centraliza o carregamento via `Loader.loadPDF` e a validação estrutural (entrada `1..4 MiB`, rejeição de PDF criptografado, `1..10` páginas, `CropBox` não nulo e ambas as dimensões finitas entre `> 0` e `<= 14.400` pontos), garantindo fechamento de `PDDocument` em falhas e uso exclusivo dentro do subprocesso trabalhador em `PdfSeguro.main` e `TextoPdf.lerNoProcessoFilho`.
- **Endurecimento documentado:** `PdfSeguro` anteriormente verificava `Math.max(width, height) > 0`, o que aceitava página com um eixo zerado/negativo se o outro fosse positivo; com `ValidadorPdf`, `PdfSeguro` passa a exigir ambos os eixos positivos e finitos, alinhado a `TextoPdf`.
- **Preservação e reuso:** mantidos todos os limites (`4 MiB` entrada/saída, `10` páginas, `14.400` pontos, `2` vagas por JVM, `-Xmx160m`, `-XX:MaxDirectMemorySize=16m`, timeout `15 s`, ambiente restrito, sem JS documental) e a compatibilidade com `CifraDocumental`. O processo separado permanece uma camada de contenção de recursos e falhas, não um sandbox completo do sistema operacional. O núcleo `br.fairgo.documentos` permanece independente das políticas do Driver (`Cofre` atua como adaptador FAIRGO) e pronto para reuso por Admin, Passenger e FairGo Recharge; a eliminação da reextração duplicada do CRLV (`DUP-03`) segue reservada para a `ARQ-803.5`.

## DOC-002.6 — Visualização integrada de documentos PDF no Admin

- **Decisão arquitetural (renderização segura no backend vs biblioteca PDF local no navegador):** optou-se pela **renderização segura por página no backend** (`PdfVisualizacao`, usando `ProcessoPdf` + `ValidadorPdf` + Apache PDFBox já homologados) em vez de empacotar uma biblioteca PDF/WASM no navegador. A escolha evita novas dependências e riscos de CVE no cliente, não exige flexibilizar a CSP (`default-src 'none'`, `img-src 'self' blob:`, `object-src 'none'`), elimina execução de parser PDF no navegador e aproveita os limites de subprocesso (`-Xmx160m`, `-XX:MaxDirectMemorySize=16m`, `Semaphore(2)`, timeout de 15 s e máximo de 10 páginas).
- **Fluxo e contratos (`ValidacaoAdmin`):** `GET /api/admin/validacao/{alvo}/{id}/documentos/{revisao}/paginas` retorna `{ "totalPaginas": N }` e `GET /api/admin/validacao/{alvo}/{id}/documentos/{revisao}/paginas/{pagina}` retorna a página solicitada (`1..N`) em `image/jpeg` com `Cache-Control: no-store`. O download completo via `GET .../documentos/{revisao}` permanece disponível como opção secundária.
- **Painel e vínculo de conferência (`painel.js`, `index.html`, `painel.css`):** o visor integrado oferece navegação entre páginas, indicador `Página X de Y`, zoom em degraus (`50%` a `200%`), ajuste à largura, estados de carregamento/erro, limpeza de Blob URLs/controladores ao fechar ou trocar contexto e descarte de respostas tardias por geração/contexto. O checkbox `Conferi este documento` só é habilitado após abertura bem-sucedida da primeira página (ou JPEG), vinculado ao administrador, contexto, cadastro, tipo e UUID exato da revisão, preservando a confirmação manual e sem atestar autenticidade oficial (`DA-05`).
- **Limitações identificadas:** mantém o teto vigente de até 10 páginas e 4 MiB por documento, compartilha as 2 vagas simultâneas de subprocesso (`Semaphore(2)` em `ProcessoPdf`) com conversões de upload (podendo responder `503` sob pico concorrente) e adota níveis discretos de zoom (`50%`–`200%`) via classes CSS para manter a CSP livre de estilos inline.
