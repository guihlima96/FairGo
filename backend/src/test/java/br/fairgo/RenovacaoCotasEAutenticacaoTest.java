package br.fairgo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.Proxy;
import java.security.SecureRandom;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** SEC-002.0.3 — cotas de renovação, filtro real SegurancaDriver, contenção e EXPLAIN (PostgreSQL). */
@EnabledIfEnvironmentVariable(named = "PGDATABASE", matches = ".+_test")
class RenovacaoCotasEAutenticacaoTest {
    private JdbcTemplate db;
    private UUID titular;
    private final Set<String> chavesLimpar = ConcurrentHashMap.newKeySet();

    @BeforeEach void preparar() {
        db = BancoTeste.preparar();
        titular = BancoTeste.motorista(db, UUID.randomUUID() + "@example.invalid");
        BancoTeste.limparChave(db, "renovacao-global");
        chavesLimpar.add("renovacao-global");
        SecurityContextHolder.clearContext();
    }

    @AfterEach void limpar() {
        SecurityContextHolder.clearContext();
        if (db == null) return;
        for (String c : chavesLimpar) BancoTeste.limparChave(db, c);
        BancoTeste.removerMotorista(db, titular);
    }

    private SessoesDriver sessoes(int segundos, int dias) {
        return new SessoesDriver(db, BancoTeste.transacao(db),
                new LimiteSessoes(db, new PoliticaSessao(5)), segundos, dias);
    }

    private TentativasDriver tentativas(int origem, int global) {
        return new TentativasDriver(new ControleTentativas(db), null,
                new PoliticaRenovacao(origem, global, 900), null);
    }

    private HttpServletRequest req(String ip, String... auths) {
        chavesLimpar.add("renovacao-ip:" + ip);
        return (HttpServletRequest) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{HttpServletRequest.class}, (p, m, a) -> switch (m.getName()) {
                    case "getRemoteAddr" -> ip;
                    case "getHeaders" -> "Authorization".equals(a[0])
                            ? Collections.enumeration(List.of(auths))
                            : Collections.emptyEnumeration();
                    case "getHeader" -> "Authorization".equals(a[0]) && auths.length > 0 ? auths[0] : null;
                    default -> null;
                });
    }

    private static HttpServletResponse resVazia() {
        return (HttpServletResponse) Proxy.newProxyInstance(
                RenovacaoCotasEAutenticacaoTest.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class}, (p, m, a) -> switch (m.getName()) {
                    case "isCommitted" -> false;
                    default -> null;
                });
    }

    @Test void cotaPorOrigemProtegeContraMalformadasSemConsumirGlobalEEsgotaGlobal() {
        var s = sessoes(900, 30);
        var api = new RenovacaoSessaoDriver(s, tentativas(3, 4));
        String ipA = "198.51.100.10";
        String ipB = "198.51.100.11";

        for (int i = 0; i < 3; i++) {
            var ex = assertThrows(ResponseStatusException.class, () -> api.renovar(req(ipA, "Refresh invalido")));
            assertEquals(401, ex.getStatusCode().value());
        }
        var exOrigem = assertThrows(ResponseStatusException.class, () -> api.renovar(req(ipA, "Refresh invalido")));
        assertEquals(429, exOrigem.getStatusCode().value());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM limites_driver WHERE chave=?",
                Integer.class, TokenOpaco.hash("renovacao-global")));

        var par = s.emitir(titular, true);
        String rfr = par.renovacao();
        for (int i = 0; i < 4; i++) {
            par = api.renovar(req(ipB + "-" + i, "Refresh " + rfr));
            rfr = par.renovacao();
        }
        String ultimo = rfr;
        var exGlobal = assertThrows(ResponseStatusException.class,
                () -> api.renovar(req("198.51.100.99", "Refresh " + ultimo)));
        assertEquals(429, exGlobal.getStatusCode().value());
    }

    @Test void concorrenciaEntreMultiplasOrigensEMedicaoDeContencao() throws Exception {
        var s = sessoes(900, 30);
        // Parâmetros equivalentes entre sequencial e concorrente (origem=50, global=50, 16 chamadas).
        var api = new RenovacaoSessaoDriver(s, tentativas(50, 50));
        long[] seqNanos = new long[16];
        long inicioSeq = System.nanoTime();
        for (int i = 0; i < 16; i++) {
            long t0 = System.nanoTime();
            try { api.renovar(req("203.0.114." + i, "Refresh rfr_" + String.format("%064x", i + 1))); }
            catch (ResponseStatusException ignored) {}
            seqNanos[i] = System.nanoTime() - t0;
        }
        long totalSeqMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicioSeq);

        BancoTeste.limparChave(db, "renovacao-global");
        int threads = 16;
        var pool = Executors.newFixedThreadPool(threads);
        var largada = new CountDownLatch(1);
        long inicioConc = System.nanoTime();
        try {
            var futuros = new ArrayList<Future<long[]>>();
            for (int i = 0; i < threads; i++) {
                String ip = "203.0.113." + i;
                String rfr = "Refresh rfr_" + String.format("%064x", i + 100);
                futuros.add(pool.submit(() -> {
                    largada.await();
                    long t0 = System.nanoTime();
                    int code = 200;
                    try { api.renovar(req(ip, rfr)); }
                    catch (ResponseStatusException e) { code = e.getStatusCode().value(); }
                    return new long[]{code, System.nanoTime() - t0};
                }));
            }
            largada.countDown();
            var codigos = new ArrayList<Long>();
            long[] concNanos = new long[threads];
            for (int i = 0; i < threads; i++) {
                long[] r = futuros.get(i).get(20, TimeUnit.SECONDS);
                codigos.add(r[0]);
                concNanos[i] = r[1];
            }
            long totalConcMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicioConc);
            Arrays.sort(seqNanos);
            Arrays.sort(concNanos);
            System.out.printf(Locale.ROOT,
                    "[MEDICAO-CONTENCAO] seq16(50/50) total=%dms p95=%.2fms | conc16(50/50) total=%dms p95=%.2fms%n",
                    totalSeqMs, seqNanos[15] / 1e6, totalConcMs, concNanos[15] / 1e6);
            assertEquals(16, codigos.stream().filter(c -> c == 401L).count());

            // Cenário concorrente com teto global reduzido (12) comprova 429 exato sob disputa.
            BancoTeste.limparChave(db, "renovacao-global");
            var apiLimite = new RenovacaoSessaoDriver(s, tentativas(50, 12));
            var largadaLim = new CountDownLatch(1);
            var futurosLim = new ArrayList<Future<Integer>>();
            for (int i = 0; i < threads; i++) {
                String ip = "203.0.115." + i;
                String rfr = "Refresh rfr_" + String.format("%064x", i + 200);
                futurosLim.add(pool.submit(() -> {
                    largadaLim.await();
                    try { apiLimite.renovar(req(ip, rfr)); return 200; }
                    catch (ResponseStatusException e) { return e.getStatusCode().value(); }
                }));
            }
            largadaLim.countDown();
            var codigosLim = new ArrayList<Integer>();
            for (var f : futurosLim) codigosLim.add(f.get(20, TimeUnit.SECONDS));
            assertEquals(12, codigosLim.stream().filter(c -> c == 401).count());
            assertEquals(4, codigosLim.stream().filter(c -> c == 429).count());
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void filtroRealAutenticaLegadaERotativaEValidaIsolamentoEPlanos() throws Exception {
        var s = sessoes(900, 30);
        var legada = s.emitir(titular, false);
        var rotativa = s.emitir(titular, true);
        var rotativaSubstituida = rotativa.token();
        var rotativaAtual = s.renovar(rotativa.renovacao());

        var filtro = new SegurancaDriver().filtroBearer(db);
        FilterChain noop = (rq, rs) -> {};
        var res = resVazia();

        for (String tok : List.of(legada.token(), rotativaAtual.token())) {
            SecurityContextHolder.clearContext();
            filtro.doFilter(req("127.0.0.1", "Bearer " + tok), res, noop);
            assertEquals(titular.toString(), SecurityContextHolder.getContext().getAuthentication().getName());
        }

        // Cabeçalho duplicado/ambíguo e credencial substituída são rejeitados.
        SecurityContextHolder.clearContext();
        filtro.doFilter(req("127.0.0.1", "Bearer " + legada.token(), "Bearer " + rotativaAtual.token()), res, noop);
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        SecurityContextHolder.clearContext();
        filtro.doFilter(req("127.0.0.1", "Bearer " + rotativaSubstituida), res, noop);
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        // Token Admin válido não autentica no filtro Driver.
        byte[] raw = new byte[32];
        new SecureRandom().nextBytes(raw);
        String adminToken = HexFormat.of().formatHex(raw);
        String adminDigest = TokenOpaco.hash(adminToken);
        db.update("INSERT INTO credenciais_admin(digest,admin_id,expira_em,revogada) VALUES (?,'adm-sec',now()+interval '1 hour',false)",
                adminDigest);
        try {
            SecurityContextHolder.clearContext();
            filtro.doFilter(req("127.0.0.1", "Bearer " + adminToken), res, noop);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        } finally {
            db.update("DELETE FROM credenciais_admin WHERE digest=?", adminDigest);
        }

        // Fronteiras temporais (clock_timestamp) invalidam legada e rotativa.
        db.update("UPDATE sessoes_driver SET expira_em=clock_timestamp() WHERE digest=?",
                TokenOpaco.hash(legada.token()));
        db.update("UPDATE renovacoes_driver SET acesso_ate=clock_timestamp() WHERE acesso=?",
                TokenOpaco.hash(rotativaAtual.token()));
        for (String tok : List.of(legada.token(), rotativaAtual.token())) {
            SecurityContextHolder.clearContext();
            filtro.doFilter(req("127.0.0.1", "Bearer " + tok), res, noop);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }

        // Evidência EXPLAIN dos planos de execução com enable_seqscan = off.
        String plano = BancoTeste.transacao(db).execute(st -> {
            db.execute("SET LOCAL enable_seqscan = off");
            String d = TokenOpaco.hash(rotativaAtual.token());
            return String.join("\n", db.queryForList("""
                    EXPLAIN (FORMAT TEXT)
                    SELECT usuario_id FROM sessoes_driver
                    WHERE digest=? AND expira_em > clock_timestamp()
                    UNION ALL
                    SELECT s.usuario_id FROM renovacoes_driver r JOIN sessoes_driver s ON s.digest=r.sessao
                    WHERE r.acesso=? AND r.atual AND r.acesso_ate > clock_timestamp() AND r.renovacao_ate > clock_timestamp()
                    """, String.class, d, d));
        });
        System.out.println("[EXPLAIN-SEGURANCA-DRIVER]\n" + plano);
        assertTrue(plano.contains("Index Scan"), plano);
    }
}
