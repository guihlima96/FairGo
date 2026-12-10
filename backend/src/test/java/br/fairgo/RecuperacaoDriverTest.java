package br.fairgo;

import java.security.SecureRandom;
import br.fairgo.seguranca.ConfiguracaoSenhas;
import br.fairgo.seguranca.DerivacaoLimitada;
import br.fairgo.seguranca.VerificadorCredencial;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Proxy;
import org.springframework.web.server.ResponseStatusException;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.*;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named="PGDATABASE", matches=".+_test")
class RecuperacaoDriverTest {
    private final UUID titular = UUID.randomUUID();
    private final String email = titular + "@example.invalid";
    private static final Duration PRAZO_TESTE = Duration.ofMinutes(2);
    private JdbcTemplate db;
    private RecuperacaoDriver servico;

    @BeforeEach void preparar() {
        var fonte = new DriverManagerDataSource(System.getenv("FAIRGO_DB_URL"),
                System.getenv("FAIRGO_DB_USER"), System.getenv("FAIRGO_DB_PASSWORD"));
        var banco = new JdbcTemplate(fonte);
        assertEquals(System.getenv("PGDATABASE"), banco.queryForObject("SELECT current_database()", String.class));
        new ResourceDatabasePopulator(new ClassPathResource("schema.sql"),
                new ClassPathResource("driver.sql")).execute(fonte);
        db = banco;
        servico = new RecuperacaoDriver(db, new TransactionTemplate(new DataSourceTransactionManager(fonte)),
                new ConfiguracaoSenhas().passwordEncoder(2));
        db.update("INSERT INTO usuarios(id,nome,email,perfil) VALUES (?,'Teste',?,'MOTORISTA')", titular,email);
        String cpf = String.format(Locale.ROOT,"%011d",new SecureRandom().nextLong(100_000_000_000L));
        db.update("INSERT INTO contas_driver(usuario_id,cpf,celular,senha_hash) VALUES (?,?,'+5511999990000','fixture')",
                titular,cpf);
    }

    @AfterEach void limpar() {
        if (db == null) return;
        db.update("DELETE FROM recuperacoes_driver WHERE usuario_id=?", titular);
        db.update("DELETE FROM contas_driver WHERE usuario_id=?", titular);
        db.update("DELETE FROM usuarios WHERE id=?", titular);
    }

    private void verificar() {
        db.update("UPDATE contas_driver SET email_verificado=true WHERE usuario_id=?", titular);
    }

    @Test void entregaAssincronaPermiteRecuperarComTokenDoEmail() throws Exception {
        verificar();
        var caixa = new ArrayBlockingQueue<br.fairgo.notificacoes.Mensagem>(1);
        var emailTeste = new br.fairgo.notificacoes.EmailHomologacao(m -> {
            caixa.add(m);
            return br.fairgo.notificacoes.Resultado.ACEITO;
        }, Set.of(email));
        var fluxo = new EntregaDriver(null, servico, emailTeste, 600);
        try {
            fluxo.solicitarRecuperacao(email);
            var mensagem = caixa.poll(5, TimeUnit.SECONDS);
            assertNotNull(mensagem);
            assertEquals(email, mensagem.destino());
            var token = java.util.regex.Pattern.compile("rec_[0-9a-f]{64}").matcher(mensagem.texto());
            assertTrue(token.find());
            assertTrue(servico.redefinir(token.group(), "Senha de teste ficticia"));
            assertFalse(servico.redefinir(token.group(), "Senha de teste ficticia"));
        } finally { fluxo.encerrar(); }
    }

    @Test void recuperacaoPublicaConcorrenteEmiteUmaVezParaDestinoVerificado() throws Exception {
        assertTrue(servico.emitirParaEmail(email, PRAZO_TESTE).isEmpty());
        verificar();
        var barreira = new CyclicBarrier(2);
        Callable<Optional<RecuperacaoDriver.Entrega>> chamada = () -> {
            barreira.await(10,TimeUnit.SECONDS);
            return servico.emitirParaEmail(email, PRAZO_TESTE);
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var primeira = pool.submit(chamada);
            var segunda = pool.submit(chamada);
            var entregas = java.util.stream.Stream.of(primeira.get(15, TimeUnit.SECONDS),
                    segunda.get(15, TimeUnit.SECONDS)).flatMap(Optional::stream).toList();
            assertEquals(1, entregas.size());
            assertEquals(email, entregas.get(0).destino());
            assertTrue(servico.redefinir(entregas.get(0).token(), "Senha ficticia de teste"));
        } finally { pool.shutdownNow(); }
    }

    private TransactionTemplate transacao() {
        return new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
    }

    private abstract static class EncoderTeste implements PasswordEncoder {
        public boolean matches(CharSequence senha, String hash) { throw new AssertionError(); }
    }

    @Test void saturacaoPreservaTokenSenhaESessao() throws Exception {
        verificar();
        String token = servico.emitir(titular,PRAZO_TESTE).orElseThrow().token();
        var sessoes = new SessoesDriver(db, transacao(), new LimiteSessoes(db, new PoliticaSessao(3)), 900, 30);
        var par = transacao().execute(status -> sessoes.emitir(titular, true));
        var entrada = new CountDownLatch(1);
        var liberar = new CountDownLatch(1);
        var limitado = new DerivacaoLimitada(new EncoderTeste() {
            public String encode(CharSequence senha) {
                assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                if (!"ocupar".contentEquals(senha)) return "novo";
                entrada.countDown();
                try { assertTrue(liberar.await(10,TimeUnit.SECONDS)); }
                catch (InterruptedException e) { throw new AssertionError(e); }
                return "novo";
            }
        },1);
        var reset = new RecuperacaoDriver(db,transacao(),limitado);
        var tentativas = new TentativasDriver(null,null,null,null) {
            @Override void limitarOrigem(String chave,int maximo) {}
        };
        var servicoSessoes = new SessoesDriver(db, BancoTeste.transacao(db), new LimiteSessoes(db, new PoliticaSessao(3)), 900, 30);
        var contas = new ContaDriver(db,transacao(),limitado,reset,tentativas,null,
                new AutenticacaoDriver(db, transacao(), new VerificadorCredencial(limitado), tentativas, servicoSessoes));
        String outroEmail = UUID.randomUUID()+"@example.invalid";
        String cpf = String.format(Locale.ROOT,"%011d",new SecureRandom().nextLong(100_000_000_000L));
        var cadastro = new ContaDriver.Cadastro("Teste",cpf,"11999990000",outroEmail,"teste1234");
        var pool = Executors.newSingleThreadExecutor();
        try {
            var ocupante = pool.submit(() -> limitado.encode("ocupar"));
            assertTrue(entrada.await(10,TimeUnit.SECONDS));
            assertThrows(DerivacaoLimitada.Saturada.class, () -> contas.cadastrar(cadastro,requisicao()));
            assertEquals(0,db.queryForObject("SELECT count(*) FROM usuarios WHERE email=?",Integer.class,outroEmail));
            assertFalse(reset.redefinir("invalido","teste"));
            assertThrows(DerivacaoLimitada.Saturada.class, () -> reset.redefinir(token,"teste"));
            assertEquals("fixture",db.queryForObject("SELECT senha_hash FROM contas_driver WHERE usuario_id=?",String.class,titular));
            assertEquals(1,db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",Integer.class,titular));
            liberar.countDown();
            ocupante.get(10,TimeUnit.SECONDS);
            assertNotNull(contas.cadastrar(cadastro,requisicao()).id());
            assertTrue(reset.redefinir(token,"teste"));
            assertEquals(401, assertThrows(org.springframework.web.server.ResponseStatusException.class,
                    () -> sessoes.renovar(par.renovacao())).getStatusCode().value());
            assertFalse(reset.redefinir(token,"teste"));
        } finally {
            liberar.countDown(); pool.shutdownNow();
            db.update("DELETE FROM contas_driver WHERE usuario_id IN (SELECT id FROM usuarios WHERE email=?)",outroEmail);
            db.update("DELETE FROM usuarios WHERE email=?",outroEmail);
            db.update("DELETE FROM sessoes_driver WHERE usuario_id=?", titular);
        }
    }

    @Test void tokenInvalidadoDuranteDerivacao() {
        verificar();
        for (String evento : List.of("expirar","substituir","desverificar")) {
            String token = servico.emitir(titular,PRAZO_TESTE).orElseThrow().token();
            var reset = new RecuperacaoDriver(db, transacao(), new EncoderTeste() {
                public String encode(CharSequence senha) {
                    assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
                    switch (evento) {
                        case "expirar" -> db.update("UPDATE recuperacoes_driver SET expira_em=now() WHERE usuario_id=?",titular);
                        case "substituir" -> servico.emitir(titular,PRAZO_TESTE).orElseThrow();
                        case "desverificar" -> db.update("UPDATE contas_driver SET email_verificado=false WHERE usuario_id=?",titular);
                    }
                    return "inutilizado";
                }
            });
            assertFalse(reset.redefinir(token,"teste"),evento);
        }
        assertEquals("fixture",db.queryForObject("SELECT senha_hash FROM contas_driver WHERE usuario_id=?",String.class,titular));
    }

    private HttpServletRequest requisicao() {
        return (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (proxy,metodo,args) -> switch (metodo.getName()) {
                    case "getRemoteAddr" -> "127.0.0.1";
                    case "getHeaders" -> Collections.emptyEnumeration();
                    default -> null;
                });
    }

    @Test void loginReconfereHashDepoisDeRedefinicaoEUsaFicticioParaAusente() {
        verificar();
        String token = servico.emitir(titular,PRAZO_TESTE).orElseThrow().token();
        var encoder = new EncoderTeste() {
            public String encode(CharSequence valor) { return "hash-ficticio-teste"; }
            public boolean matches(CharSequence senha,String hash) {
                if ("ausente".contentEquals(senha)) {
                    assertEquals("hash-ficticio-teste",hash);
                    return false;
                }
                assertEquals("fixture",hash);
                assertTrue(servico.redefinir(token,"nova-senha-teste"));
                return true;
            }
        };
        var tentativas = new TentativasDriver(null,null,null,null) {
            @Override void limitarOrigemLogin(String origem) {}
            @Override public Login reservarLogin(String origem,String conta) { return null; }
            @Override void sucesso(Login reserva) { fail("Login recusado não devolve reserva"); }
        };
        var sessoes = new SessoesDriver(db, BancoTeste.transacao(db), new LimiteSessoes(db, new PoliticaSessao(3)), 900, 30);
        var contas = new ContaDriver(db,transacao(),encoder,servico,tentativas,null,
                new AutenticacaoDriver(db, transacao(), new VerificadorCredencial(encoder), tentativas, sessoes));
        var req = requisicao();
        for (var login : List.of(new ContaDriver.Login(email,"antiga"),
                new ContaDriver.Login(UUID.randomUUID().toString(),"ausente"))) {
            var falha = assertThrows(ResponseStatusException.class, () -> contas.entrar(login,req));
            assertEquals(401,falha.getStatusCode().value());
        }
        assertEquals(0,db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",Integer.class,titular));
    }

    @Test void destinoSubstituicaoEExpiracao() {
        assertTrue(servico.emitir(titular,PRAZO_TESTE).isEmpty());
        verificar();
        var anterior = servico.emitir(titular,PRAZO_TESTE).orElseThrow();
        var atual = servico.emitir(titular,PRAZO_TESTE).orElseThrow();
        assertTrue(atual.token().matches("rec_[0-9a-f]{64}"));
        assertEquals(email, atual.destino());
        assertEquals("Entrega[protegida]", atual.toString());
        assertFalse(servico.redefinir(anterior.token(),"Senha fictícia anterior"));
        assertEquals(TokenOpaco.hash(atual.token()), db.queryForObject(
                "SELECT digest FROM recuperacoes_driver WHERE usuario_id=?",String.class,titular));
        db.update("UPDATE recuperacoes_driver SET expira_em=now() WHERE usuario_id=?",titular);
        assertFalse(servico.redefinir(atual.token(),"Senha fictícia vencida"));
        var antesDaTroca = servico.emitir(titular,PRAZO_TESTE).orElseThrow();
        db.update("UPDATE usuarios SET email=? WHERE id=?", "novo-"+email,titular);
        assertTrue(servico.emitir(titular,PRAZO_TESTE).isEmpty());
        db.update("UPDATE usuarios SET email=? WHERE id=?", email,titular);
        verificar();
        assertFalse(servico.redefinir(antesDaTroca.token(),"Senha fictícia antiga"));
    }

    @Test void emissoesConcorrentesMantemUmTokenConsumivel() throws Exception {
        verificar();
        var inicio = new CyclicBarrier(2);
        Callable<RecuperacaoDriver.Entrega> emitir = () -> {
            inicio.await(10,TimeUnit.SECONDS);
            return servico.emitir(titular,PRAZO_TESTE).orElseThrow();
        };
        var pool = Executors.newFixedThreadPool(2);
        try {
            var a = pool.submit(emitir);
            var b = pool.submit(emitir);
            var primeira = a.get(15,TimeUnit.SECONDS);
            var segunda = b.get(15,TimeUnit.SECONDS);
            assertNotEquals(primeira.referencia(), segunda.referencia());
            assertTrue(servico.redefinir(primeira.token(),"Senha fictícia de teste") ^
                       servico.redefinir(segunda.token(),"Senha fictícia de teste"));
            assertFalse(servico.redefinir(primeira.token(),"Senha fictícia repetida"));
            assertFalse(servico.redefinir(segunda.token(),"Senha fictícia repetida"));
        } finally {
            pool.shutdownNow();
        }
    }
}
