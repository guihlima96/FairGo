package br.fairgo;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** SEC-002.0.2 — retenção, expurgo em lotes, revalidação sob lock e concorrência no PostgreSQL (AUD71-02). */
@EnabledIfEnvironmentVariable(named = "PGDATABASE", matches = ".+_test")
class ExpurgoSessoesDriverTest {
    private JdbcTemplate db;
    private UUID titular;
    private UUID outro;

    @BeforeEach void preparar() {
        db = BancoTeste.preparar();
        titular = BancoTeste.motorista(db, UUID.randomUUID() + "@example.invalid");
        outro = BancoTeste.motorista(db, UUID.randomUUID() + "@example.invalid");
    }

    @AfterEach void limpar() {
        if (db == null) return;
        BancoTeste.removerMotorista(db, titular);
        BancoTeste.removerMotorista(db, outro);
    }

    private SessoesDriver sessoes(int maxDispositivos) {
        return new SessoesDriver(db, BancoTeste.transacao(db),
                new LimiteSessoes(db, new PoliticaSessao(maxDispositivos)), 900, 30);
    }

    private ExpurgoSessoesDriver expurgo(boolean habilitado, int lote) {
        return new ExpurgoSessoesDriver(db, BancoTeste.transacao(db),
                new PoliticaExpurgoSessoes(habilitado, lote, 300, 60), new MetricasExpurgoSessoes());
    }

    @Test void preservaAtivasEConsumidasERemoveVencidasComDeteccaoDeReutilizacao() {
        var s = sessoes(10);
        var legadaVencida = s.emitir(titular, false);
        var legadaValida = s.emitir(titular, false);
        var rotativaVencida = s.emitir(titular, true);
        var rotativaAtiva = s.emitir(titular, true);

        var parNovo = s.renovar(rotativaAtiva.renovacao());

        db.update("UPDATE sessoes_driver SET expira_em=now()-interval '1 minute' WHERE digest=?",
                TokenOpaco.hash(legadaVencida.token()));
        db.update("UPDATE renovacoes_driver SET renovacao_ate=now()-interval '1 minute' WHERE digest=?",
                TokenOpaco.hash(rotativaVencida.renovacao()));

        int removidas = expurgo(true, 200).executarCiclo();
        assertEquals(2, removidas);

        assertEquals(1, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE digest=?",
                Integer.class, TokenOpaco.hash(legadaValida.token())));
        assertEquals(2, db.queryForObject("""
                SELECT count(*) FROM renovacoes_driver WHERE sessao=(SELECT sessao FROM renovacoes_driver WHERE acesso=?)
                """, Integer.class, TokenOpaco.hash(parNovo.token())));

        var ex = assertThrows(ResponseStatusException.class, () -> s.renovar(rotativaAtiva.renovacao()));
        assertEquals(401, ex.getStatusCode().value());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM renovacoes_driver WHERE acesso=?",
                Integer.class, TokenOpaco.hash(parNovo.token())));
    }

    @Test void preservaLimpezaNoEmitirEProcessaVolumeMaiorQueLoteComIdempotencia() {
        var s = sessoes(20);
        for (int i = 0; i < 13; i++) {
            s.emitir(titular, false);
        }
        assertEquals(13, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                Integer.class, titular));
        db.update("UPDATE sessoes_driver SET expira_em=now()-interval '1 minute' WHERE usuario_id=?", titular);
        assertEquals(13, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                Integer.class, titular));

        var desabilitado = expurgo(false, 5);
        desabilitado.executarAgendado();
        assertEquals(13, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                Integer.class, titular));

        var job = expurgo(true, 5);
        assertEquals(13, job.executarCiclo());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                Integer.class, titular));
        assertEquals(0, job.executarCiclo());

        s.emitir(outro, false);
        db.update("UPDATE sessoes_driver SET expira_em=now()-interval '1 minute' WHERE usuario_id=?", outro);
        s.emitir(outro, false);
        assertEquals(1, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                Integer.class, outro));
    }

    @Test void revalidacaoSobBloqueioImpedeExclusaoDeFamiliaRenovadaConcorrentemente() throws Exception {
        var s = sessoes(10);
        var par = s.emitir(titular, true);
        db.update("UPDATE renovacoes_driver SET renovacao_ate=now()-interval '1 minute' WHERE digest=?",
                TokenOpaco.hash(par.renovacao()));

        var leituraFeita = new CountDownLatch(1);
        var renovacaoConcluida = new CountDownLatch(1);
        var pool = Executors.newSingleThreadExecutor();
        try {
            var expurgoF = pool.submit(() -> expurgo(true, 200).expurgarLote(() -> {
                leituraFeita.countDown();
                try {
                    assertTrue(renovacaoConcluida.await(10, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }));

            assertTrue(leituraFeita.await(10, TimeUnit.SECONDS));
            BancoTeste.transacao(db).executeWithoutResult(st -> {
                db.queryForObject("SELECT usuario_id FROM contas_driver WHERE usuario_id=? FOR UPDATE",
                        UUID.class, titular);
                db.update("UPDATE renovacoes_driver SET renovacao_ate=now()+interval '30 days' WHERE digest=?",
                        TokenOpaco.hash(par.renovacao()));
            });
            renovacaoConcluida.countDown();

            assertEquals(0, expurgoF.get(15, TimeUnit.SECONDS));
            assertEquals(1, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                    Integer.class, titular));
            assertNotNull(s.renovar(par.renovacao()).renovacao());
        } finally {
            renovacaoConcluida.countDown();
            pool.shutdownNow();
        }
    }

    @Test void concorrenciaEntreMultiplasInstanciasRenovacaoELogoutSemConflito() throws Exception {
        var s = sessoes(30);
        for (int i = 0; i < 16; i++) {
            s.emitir(outro, false);
        }
        assertEquals(16, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                Integer.class, outro));
        db.update("UPDATE sessoes_driver SET expira_em=now()-interval '1 minute' WHERE usuario_id=?", outro);
        assertEquals(16, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                Integer.class, outro));

        var ativa1 = s.emitir(titular, true);
        var ativa2 = s.emitir(titular, true);

        var pool = Executors.newFixedThreadPool(6);
        var largada = new CountDownLatch(1);
        try {
            var tarefasExpurgo = new ArrayList<Future<Integer>>();
            for (int i = 0; i < 4; i++) {
                tarefasExpurgo.add(pool.submit(() -> {
                    largada.await();
                    return expurgo(true, 4).executarCiclo();
                }));
            }
            var renovacaoF = pool.submit(() -> {
                largada.await();
                return s.renovar(ativa1.renovacao());
            });
            var logoutF = pool.submit(() -> {
                largada.await();
                s.revogar(titular, ativa2.token());
                return null;
            });

            largada.countDown();
            int totalRemovido = 0;
            for (var f : tarefasExpurgo) totalRemovido += f.get(20, TimeUnit.SECONDS);
            var renovada = renovacaoF.get(20, TimeUnit.SECONDS);
            logoutF.get(20, TimeUnit.SECONDS);

            assertEquals(16, totalRemovido);
            assertNotNull(renovada.renovacao());
            assertEquals(0, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                    Integer.class, outro));
            assertEquals(1, db.queryForObject("SELECT count(*) FROM sessoes_driver WHERE usuario_id=?",
                    Integer.class, titular));
        } finally {
            pool.shutdownNow();
        }
    }
}
