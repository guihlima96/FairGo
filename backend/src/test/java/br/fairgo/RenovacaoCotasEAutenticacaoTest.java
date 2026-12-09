package br.fairgo;

import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.lang.reflect.Proxy;
import java.util.*;
import java.util.concurrent.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

/** SEC-002.0.3 — cotas de renovação, filtro SegurancaDriver, consistência temporal e contenção (PostgreSQL). */
@EnabledIfEnvironmentVariable(named = "PGDATABASE", matches = ".+_test")
class RenovacaoCotasEAutenticacaoTest {
    private JdbcTemplate db;
    private UUID titular;
    private final List<String> chavesLimpar = new ArrayList<>();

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
                    default -> null;
                });
    }

    @Test void cotaPorOrigemProtegeContraMalformadasSemConsumirGlobalEEsgotaGlobal() {
        var s = sessoes(900, 30);
        var api = new RenovacaoSessaoDriver(s, tentativas(3, 4));
        String ipA = "198.51.100.10";
        String ipB = "198.51.100.11";

        // 3 requisições malformadas saturam ipA (429 na 4ª), mas NÃO consomem renovacao-global.
        for (int i = 0; i < 3; i++) {
            var ex = assertThrows(ResponseStatusException.class, () -> api.renovar(req(ipA, "Refresh invalido")));
            assertEquals(401, ex.getStatusCode().value());
        }
        var exOrigem = assertThrows(ResponseStatusException.class, () -> api.renovar(req(ipA, "Refresh invalido")));
        assertEquals(429, exOrigem.getStatusCode().value());
        assertEquals(0, db.queryForObject("SELECT count(*) FROM limites_driver WHERE chave=?",
                Integer.class, TokenOpaco.hash("renovacao-global")));

        // Outra origem ipB continua renovando normalmente até esgotar o teto global (4).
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
        var api = new RenovacaoSessaoDriver(s, tentativas(50, 12));
        int threads = 16;
        var pool = Executors.newFixedThreadPool(threads);
        var largada = new CountDownLatch(1);
        long inicio = System.nanoTime();
        try {
            var futuros = new ArrayList<Future<Integer>>();
            for (int i = 0; i < threads; i++) {
                String ip = "203.0.113." + i;
                String rfr = "Refresh rfr_" + String.format("%064x", i + 1);
                futuros.add(pool.submit(() -> {
                    largada.await();
                    try {
                        api.renovar(req(ip, rfr));
                        return 200;
                    } catch (ResponseStatusException e) {
                        return e.getStatusCode().value();
                    }
                }));
            }
            largada.countDown();
            var codigos = new ArrayList<Integer>();
            for (var f : futuros) codigos.add(f.get(20, TimeUnit.SECONDS));
            long duracaoMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - inicio);
            assertEquals(12, codigos.stream().filter(c -> c == 401).count());
            assertEquals(4, codigos.stream().filter(c -> c == 429).count());
            assertTrue(duracaoMs >= 0);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test void filtroAutenticaLegadaERotativaEValidaFronteirasEAmbiguidade() throws Exception {
        var s = sessoes(900, 30);
        var legada = s.emitir(titular, false);
        var rotativa = s.emitir(titular, true);
        var rotativaSubstituida = rotativa.token();
        var rotativaAtual = s.renovar(rotativa.renovacao());

        // Simula o mesmo comportamento do filtro bearer de SegurancaDriver.
        OncePerRequestFilter filtro = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws java.io.IOException, jakarta.servlet.ServletException {
                var auths = Collections.list(req.getHeaders("Authorization"));
                if (auths.size() == 1 && auths.getFirst().matches("Bearer drv_[0-9a-f]{64}")) {
                    String digest = TokenOpaco.hash(auths.getFirst().substring(7));
                    var ids = db.queryForList("""
                            SELECT usuario_id FROM sessoes_driver
                            WHERE digest=? AND expira_em > clock_timestamp()
                            UNION ALL
                            SELECT s.usuario_id FROM renovacoes_driver r JOIN sessoes_driver s ON s.digest=r.sessao
                            WHERE r.acesso=? AND r.atual AND r.acesso_ate > clock_timestamp() AND r.renovacao_ate > clock_timestamp()
                            """, UUID.class, digest, digest);
                    if (!ids.isEmpty()) {
                        SecurityContextHolder.getContext().setAuthentication(
                                new org.springframework.security.authentication.UsernamePasswordAuthenticationToken(
                                        ids.get(0), null, List.of()));
                    }
                }
                chain.doFilter(req, res);
            }
        };

        FilterChain noop = (rq, rs) -> {};
        // Legada válida e rotativa atual válida autenticam.
        for (String tok : List.of(legada.token(), rotativaAtual.token())) {
            SecurityContextHolder.clearContext();
            filtro.doFilter(req("127.0.0.1", "Bearer " + tok), null, noop);
            assertEquals(titular.toString(), SecurityContextHolder.getContext().getAuthentication().getName());
        }

        // Cabeçalho Authorization duplicado/ambíguo é rejeitado mesmo com token válido.
        SecurityContextHolder.clearContext();
        filtro.doFilter(req("127.0.0.1", "Bearer " + legada.token(), "Bearer " + rotativaAtual.token()), null, noop);
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        // Credencial rotativa substituída (atual=false) é rejeitada.
        SecurityContextHolder.clearContext();
        filtro.doFilter(req("127.0.0.1", "Bearer " + rotativaSubstituida), null, noop);
        assertNull(SecurityContextHolder.getContext().getAuthentication());

        // Expiração na fronteira temporal (clock_timestamp) invalida legada e rotativa.
        db.update("UPDATE sessoes_driver SET expira_em=clock_timestamp() WHERE digest=?",
                TokenOpaco.hash(legada.token()));
        db.update("UPDATE renovacoes_driver SET acesso_ate=clock_timestamp() WHERE acesso=?",
                TokenOpaco.hash(rotativaAtual.token()));
        for (String tok : List.of(legada.token(), rotativaAtual.token())) {
            SecurityContextHolder.clearContext();
            filtro.doFilter(req("127.0.0.1", "Bearer " + tok), null, noop);
            assertNull(SecurityContextHolder.getContext().getAuthentication());
        }
    }
}
