package br.fairgo;

import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** SEC-001.3 — cotas de upload manual por titular e de tentativas administrativas por origem (PostgreSQL). */
@EnabledIfEnvironmentVariable(named="PGDATABASE", matches=".+_test")
class CotasSec0013Test {
    private final UUID titular = UUID.randomUUID();
    private final UUID outro = UUID.randomUUID();
    private final String origem = "203.0.113." + new Random().nextInt(200);
    private final String outraOrigem = "198.51.100." + new Random().nextInt(200);
    private JdbcTemplate db;
    private ControleTentativas controle;

    @BeforeEach void preparar() {
        db = BancoTeste.preparar();
        controle = new ControleTentativas(db);
    }

    @AfterEach void limpar() {
        for (UUID u : List.of(titular, outro)) BancoTeste.limparChave(db, "upload-manual:" + u);
        for (String o : List.of(origem, outraOrigem)) BancoTeste.limparChave(db, "admin-origem:" + o);
    }

    private TentativasUpload uploads(int maximo, int segundos) {
        return new TentativasUpload(controle, new PoliticaUploadManual(maximo, segundos));
    }

    private TentativasAdmin admin(int maximo, int segundos) {
        return new TentativasAdmin(controle, new PoliticaAdminTentativas(maximo, segundos));
    }

    private static int tooMany(Runnable acao) {
        try { acao.run(); return 200; }
        catch (ResponseStatusException e) { return e.getStatusCode().value(); }
    }

    private static List<Integer> emParalelo(int tarefas, Callable<Integer> acao) throws Exception {
        var pool = Executors.newFixedThreadPool(tarefas);
        var largada = new CountDownLatch(1);
        try {
            var futuros = new ArrayList<Future<Integer>>();
            for (int i = 0; i < tarefas; i++) futuros.add(pool.submit(() -> { largada.await(); return acao.call(); }));
            largada.countDown();
            var resultados = new ArrayList<Integer>();
            for (var f : futuros) resultados.add(f.get(20, TimeUnit.SECONDS));
            return resultados;
        } finally { pool.shutdownNow(); }
    }

    // ---- Uploads ----

    @Test void uploadsRecusamAposOLimiteEIsolamTitulares() {
        var servico = uploads(3, 900);
        for (int i = 0; i < 3; i++) servico.reservar(titular);
        assertEquals(429, tooMany(() -> servico.reservar(titular)));
        servico.reservar(outro);
    }

    @Test void uploadsConcorrentesConsomemExatamenteAUltimaReserva() throws Exception {
        var servico = uploads(5, 900);
        for (int i = 0; i < 4; i++) servico.reservar(titular);
        var resultados = emParalelo(12, () -> tooMany(() -> servico.reservar(titular)));
        assertEquals(1, resultados.stream().filter(s -> s == 200).count());
        assertEquals(11, resultados.stream().filter(s -> s == 429).count());
        assertEquals(5, db.queryForObject("SELECT contador FROM limites_driver WHERE chave=?", Integer.class,
                TokenOpaco.hash("upload-manual:" + titular)));
    }

    @Test void uploadsVoltamAposExpiracaoDaJanela() throws Exception {
        var servico = uploads(1, 1);
        servico.reservar(titular);
        assertEquals(429, tooMany(() -> servico.reservar(titular)));
        Thread.sleep(1_300);
        servico.reservar(titular);
    }

    // ---- Admin ----

    @Test void adminSaturaPorOrigemSemAfetarOutra() {
        var servico = admin(3, 300);
        for (int i = 0; i < 3; i++) assertNotNull(servico.reservar(origem));
        assertNull(servico.reservar(origem));
        assertNotNull(servico.reservar(outraOrigem));
    }

    @Test void adminDevolveReservaSomenteNaJanelaOriginal() throws Exception {
        var servico = admin(2, 300);
        var primeira = servico.reservar(origem);
        var segunda = servico.reservar(origem);
        assertNull(servico.reservar(origem));
        servico.autenticado(primeira);
        var terceira = servico.reservar(origem);
        assertNotNull(terceira);
        assertNull(servico.reservar(origem));
        servico.autenticado(segunda);
        servico.autenticado(terceira);
        assertEquals(0, db.queryForObject("SELECT contador FROM limites_driver WHERE chave=?", Integer.class,
                TokenOpaco.hash("admin-origem:" + origem)));
    }

    @Test void adminConcorrenteNuncaExcedeOOrcamento() throws Exception {
        var servico = admin(5, 300);
        var resultados = emParalelo(24, () -> servico.reservar(origem) == null ? 429 : 200);
        assertEquals(5, resultados.stream().filter(s -> s == 200).count());
        assertEquals(19, resultados.stream().filter(s -> s == 429).count());
    }

    @Test void adminBloqueioExpiraAutomaticamente() throws Exception {
        var servico = admin(1, 1);
        assertNotNull(servico.reservar(origem));
        assertNull(servico.reservar(origem));
        Thread.sleep(1_300);
        assertNotNull(servico.reservar(origem));
    }
}
