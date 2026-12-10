package br.fairgo;

import jakarta.servlet.http.HttpServletRequest;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.*;
import br.fairgo.seguranca.VerificadorCredencial;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import static org.junit.jupiter.api.Assertions.*;

/** SEC-001.3 — limite de sessões simultâneas Driver (PostgreSQL). */
@EnabledIfEnvironmentVariable(named="PGDATABASE", matches=".+_test")
class SessoesDriverTest {
    private JdbcTemplate db;
    private UUID titular;
    private UUID outro;
    private String emailTitular;
    private String emailOutro;

    @BeforeEach void preparar() {
        db = BancoTeste.preparar();
        emailTitular = UUID.randomUUID() + "@example.invalid";
        emailOutro = UUID.randomUUID() + "@example.invalid";
        titular = BancoTeste.motorista(db, emailTitular);
        outro = BancoTeste.motorista(db, emailOutro);
    }

    @AfterEach void limpar() {
        if (db == null) return;
        db.update("DELETE FROM recuperacoes_driver WHERE usuario_id IN (?,?)", titular, outro);
        BancoTeste.removerMotorista(db, titular);
        BancoTeste.removerMotorista(db, outro);
    }

    private ContaDriver contas(int maxSessoes, PasswordEncoder encoder) {
        var tx = BancoTeste.transacao(db);
        var rec = new RecuperacaoDriver(db, tx, encoder);
        var tentativas = new TentativasDriver(null, null, null, null) {
            @Override void limitarOrigemLogin(String origem) {}
            @Override public Login reservarLogin(String origem, String conta) { return null; }
            @Override void sucesso(Login reserva) {}
        };
        var sessoes = new SessoesDriver(db, BancoTeste.transacao(db), new LimiteSessoes(db, new PoliticaSessao(maxSessoes)), 900, 30);
        return new ContaDriver(db, tx, encoder, rec, tentativas, null,
                new AutenticacaoDriver(db, tx, new VerificadorCredencial(encoder), tentativas, sessoes));
    }

    private static PasswordEncoder encoderOk() {
        return new PasswordEncoder() {
            public String encode(CharSequence raw) { return "hash"; }
            public boolean matches(CharSequence raw, String encoded) { return true; }
        };
    }

    private HttpServletRequest req(String... modos) {
        return reqComCabecalho("FairGo-Sessao", modos);
    }

    private HttpServletRequest reqComCabecalho(String nome, String... valores) {
        return (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (p, m, a) -> switch (m.getName()) {
                    case "getRemoteAddr" -> "127.0.0.1";
                    case "getHeaders" -> nome.equals(a[0])
                            ? Collections.enumeration(List.of(valores))
                            : Collections.emptyEnumeration();
                    default -> null;
                });
    }

    private List<String> digestsAtivos(UUID usuario) {
        return db.queryForList("SELECT digest FROM sessoes_driver WHERE usuario_id=? ORDER BY emitida_em ASC, digest ASC",
                String.class, usuario);
    }

    @Test void mantemAteOLimiteERevogaExpiracaoMaisAntiga() {
        var api = contas(3, encoderOk());
        var tokens = new ArrayList<String>();
        for (int i = 0; i < 5; i++) {
            tokens.add(api.entrar(new ContaDriver.Login(emailTitular, "s"), req()).token());
        }
        var ativos = digestsAtivos(titular);
        assertEquals(3, ativos.size());
        assertFalse(ativos.contains(TokenOpaco.hash(tokens.get(0))));
        assertFalse(ativos.contains(TokenOpaco.hash(tokens.get(1))));
        assertTrue(ativos.contains(TokenOpaco.hash(tokens.get(2))));
        assertTrue(ativos.contains(TokenOpaco.hash(tokens.get(3))));
        assertTrue(ativos.contains(TokenOpaco.hash(tokens.get(4))));

        // Isolamento entre contas e remoção de sessão expirada antes da contagem.
        String tokenOutro = api.entrar(new ContaDriver.Login(emailOutro, "s"), req()).token();
        assertEquals(1, digestsAtivos(outro).size());
        db.update("UPDATE sessoes_driver SET expira_em=now()-interval '1 second' WHERE digest=?",
                TokenOpaco.hash(tokens.get(2)));
        String sexto = api.entrar(new ContaDriver.Login(emailTitular, "s"), req()).token();
        ativos = digestsAtivos(titular);
        assertEquals(3, ativos.size());
        assertFalse(ativos.contains(TokenOpaco.hash(tokens.get(2))));
        assertTrue(ativos.contains(TokenOpaco.hash(sexto)));
        assertEquals(List.of(TokenOpaco.hash(tokenOutro)), digestsAtivos(outro));

        // Logout remove apenas a sessão atual.
        api.sair(reqComCabecalho("Authorization", "Bearer " + tokens.get(3)), () -> titular.toString());
        ativos = digestsAtivos(titular);
        assertEquals(2, ativos.size());
        assertFalse(ativos.contains(TokenOpaco.hash(tokens.get(3))));
    }

    @Test void loginsSimultaneosNaoExcedemOLimite() throws Exception {
        var api = contas(3, encoderOk());
        int threads = 8;
        var pool = Executors.newFixedThreadPool(threads);
        var largada = new CountDownLatch(1);
        try {
            var futuros = new ArrayList<Future<String>>();
            for (int i = 0; i < threads; i++) {
                futuros.add(pool.submit(() -> {
                    largada.await();
                    return api.entrar(new ContaDriver.Login(emailTitular, "s"), req()).token();
                }));
            }
            largada.countDown();
            var emitidos = new HashSet<String>();
            for (var f : futuros) emitidos.add(TokenOpaco.hash(f.get(20, TimeUnit.SECONDS)));
            assertEquals(threads, emitidos.size());
            var ativos = digestsAtivos(titular);
            assertEquals(3, ativos.size());
            assertTrue(emitidos.containsAll(ativos));
        } finally { pool.shutdownNow(); }
    }

    @Test void recuperacaoDeSenhaRevogaTodasAsSessoes() {
        var tx = BancoTeste.transacao(db);
        var rec = new RecuperacaoDriver(db, tx, encoderOk());
        var api = contas(3, encoderOk());
        for (int i = 0; i < 3; i++) {
            api.entrar(new ContaDriver.Login(emailTitular, "s"), req());
        }
        assertEquals(3, digestsAtivos(titular).size());
        db.update("UPDATE contas_driver SET email_verificado=true WHERE usuario_id=?", titular);
        String tokenRec = rec.emitir(titular, Duration.ofMinutes(5)).orElseThrow().token();
        assertTrue(rec.redefinir(tokenRec, "nova1234"));
        assertEquals(0, digestsAtivos(titular).size());
    }

    @Test void ordenacaoPorEmissaoPreservaPosicaoEntreLegadasERotativasAposRenovacao() {
        var api = contas(3, encoderOk());
        var legada1 = api.entrar(new ContaDriver.Login(emailTitular, "s"), req());
        var rotativa2 = api.entrar(new ContaDriver.Login(emailTitular, "s"), req("rotativa"));
        var legada3 = api.entrar(new ContaDriver.Login(emailTitular, "s"), req());

        var sessoes = new SessoesDriver(db, BancoTeste.transacao(db),
                new LimiteSessoes(db, new PoliticaSessao(3)), 900, 30);
        // Renova rotativa2: atualiza ultima_atividade_em, mas não altera emitida_em.
        var renovada = sessoes.renovar(rotativa2.renovacao());
        assertNotEquals(rotativa2.token(), renovada.token());

        // 4º login deve revogar legada1 (emissão mais antiga), mantendo rotativa2 e legada3.
        var rotativa4 = api.entrar(new ContaDriver.Login(emailTitular, "s"), req("rotativa"));
        var ativos = digestsAtivos(titular);
        assertEquals(3, ativos.size());
        assertFalse(ativos.contains(TokenOpaco.hash(legada1.token())));

        // 5º login deve revogar a família de rotativa2 (segunda emissão mais antiga), mesmo após renovação recente.
        api.entrar(new ContaDriver.Login(emailTitular, "s"), req());
        assertEquals(3, digestsAtivos(titular).size());
        assertThrows(org.springframework.web.server.ResponseStatusException.class,
                () -> sessoes.renovar(renovada.renovacao()));
        assertNotNull(rotativa4.renovacao());
    }

    @Test void migracaoPreservaOrdemCronologicaEReinicializacaoEhIdempotente() {
        // Simula banco pré-migração apenas com (digest, usuario_id, expira_em).
        db.execute("ALTER TABLE sessoes_driver DROP COLUMN emitida_em, DROP COLUMN ultima_atividade_em");
        String d1 = TokenOpaco.hash(TokenOpaco.gerar("drv_"));
        String d2 = TokenOpaco.hash(TokenOpaco.gerar("drv_"));
        String d3 = TokenOpaco.hash(TokenOpaco.gerar("drv_"));
        db.update("INSERT INTO sessoes_driver(digest,usuario_id,expira_em) VALUES (?,?,now()+interval '2 hours')", d1, titular);
        db.update("INSERT INTO sessoes_driver(digest,usuario_id,expira_em) VALUES (?,?,now()+interval '4 hours')", d2, titular);
        db.update("INSERT INTO sessoes_driver(digest,usuario_id,expira_em) VALUES (?,?,now()+interval '6 hours')", d3, titular);

        var populator = new org.springframework.jdbc.datasource.init.ResourceDatabasePopulator(
                new org.springframework.core.io.ClassPathResource("driver.sql"));
        populator.execute(db.getDataSource());

        var emitidas = db.queryForList(
                "SELECT digest FROM sessoes_driver WHERE usuario_id=? ORDER BY emitida_em ASC",
                String.class, titular);
        assertEquals(List.of(d1, d2, d3), emitidas);

        // Reinicialização idempotente não sobrescreve emitida_em nem ultima_atividade_em.
        db.update("UPDATE sessoes_driver SET ultima_atividade_em=now()+interval '1 hour' WHERE digest=?", d1);
        var antes = db.queryForMap("SELECT emitida_em,ultima_atividade_em FROM sessoes_driver WHERE digest=?", d1);
        populator.execute(db.getDataSource());
        var depois = db.queryForMap("SELECT emitida_em,ultima_atividade_em FROM sessoes_driver WHERE digest=?", d1);
        assertEquals(antes, depois);

        // 4º login revoga d1 (mais antiga preexistente).
        contas(3, encoderOk()).entrar(new ContaDriver.Login(emailTitular, "s"), req());
        var restantes = digestsAtivos(titular);
        assertEquals(3, restantes.size());
        assertFalse(restantes.contains(d1));
        assertTrue(restantes.containsAll(List.of(d2, d3)));
    }
}
