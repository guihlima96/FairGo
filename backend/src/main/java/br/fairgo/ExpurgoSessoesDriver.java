package br.fairgo;

import java.sql.Array;
import java.util.List;
import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expurgo periódico em lotes das sessões legadas vencidas e famílias rotativas vencidas.
 * Adquire primeiro o bloqueio da conta (contas_driver FOR UPDATE SKIP LOCKED) e revalida a
 * elegibilidade sob esse bloqueio antes de excluir em cascata.
 */
@Component
@EnableConfigurationProperties(PoliticaExpurgoSessoes.class)
class ExpurgoSessoesDriver {
    static final int MAX_LOTES_POR_CICLO = 50;

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PoliticaExpurgoSessoes politica;
    private final MetricasExpurgoSessoes metricas;

    ExpurgoSessoesDriver(JdbcTemplate db, TransactionTemplate tx, PoliticaExpurgoSessoes politica,
                         MetricasExpurgoSessoes metricas) {
        this.db = db;
        this.tx = tx;
        this.politica = politica;
        this.metricas = metricas;
    }

    @Scheduled(fixedDelayString = "${fairgo.sessao.expurgo.intervalo-segundos:300}000",
               initialDelayString = "${fairgo.sessao.expurgo.atraso-inicial-segundos:60}000")
    void executarAgendado() {
        if (!politica.habilitado()) return;
        executarCiclo();
    }

    int executarCiclo() {
        long inicio = System.nanoTime();
        int total = 0;
        try {
            for (int i = 0; i < MAX_LOTES_POR_CICLO; i++) {
                int lote = expurgarLote();
                total += lote;
                if (lote < politica.lote()) break;
            }
            metricas.registrarExecucao(total, System.nanoTime() - inicio);
            return total;
        } catch (RuntimeException ex) {
            metricas.registrarFalha(System.nanoTime() - inicio);
            throw ex;
        }
    }

    int expurgarLote() {
        return expurgarLote(() -> {});
    }

    int expurgarLote(Runnable antesDoBloqueio) {
        List<UUID> contas = db.queryForList("""
                SELECT DISTINCT s.usuario_id
                FROM sessoes_driver s
                WHERE (
                    (s.expira_em <= clock_timestamp()
                     AND NOT EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s.digest))
                    OR EXISTS (SELECT 1 FROM renovacoes_driver r
                               WHERE r.sessao = s.digest AND r.atual AND r.renovacao_ate <= clock_timestamp())
                    OR (EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s.digest)
                        AND NOT EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s.digest AND r.atual))
                )
                ORDER BY s.usuario_id
                LIMIT ?
                """, UUID.class, politica.lote());
        if (contas.isEmpty()) return 0;
        antesDoBloqueio.run();
        Integer removidas = tx.execute(status -> {
            UUID[] candidatas = contas.toArray(UUID[]::new);
            List<UUID> bloqueadas = db.query(con -> {
                var ps = con.prepareStatement("""
                        SELECT usuario_id FROM contas_driver
                        WHERE usuario_id = ANY (?)
                        ORDER BY usuario_id
                        FOR UPDATE SKIP LOCKED
                        """);
                ps.setArray(1, con.createArrayOf("uuid", candidatas));
                return ps;
            }, (rs, n) -> rs.getObject(1, UUID.class));
            if (bloqueadas.isEmpty()) return 0;
            UUID[] contasBloqueadas = bloqueadas.toArray(UUID[]::new);
            return db.update(con -> {
                var ps = con.prepareStatement("""
                        DELETE FROM sessoes_driver s
                        WHERE s.usuario_id = ANY (?)
                          AND s.digest IN (
                              SELECT s2.digest FROM sessoes_driver s2
                              WHERE s2.usuario_id = ANY (?)
                                AND (
                                    (s2.expira_em <= clock_timestamp()
                                     AND NOT EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s2.digest))
                                    OR EXISTS (SELECT 1 FROM renovacoes_driver r
                                               WHERE r.sessao = s2.digest AND r.atual AND r.renovacao_ate <= clock_timestamp())
                                    OR (EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s2.digest)
                                        AND NOT EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s2.digest AND r.atual))
                                )
                              ORDER BY s2.usuario_id, s2.digest
                              LIMIT ?
                          )
                        """);
                Array arr = con.createArrayOf("uuid", contasBloqueadas);
                ps.setArray(1, arr);
                ps.setArray(2, arr);
                ps.setInt(3, politica.lote());
                return ps;
            });
        });
        return removidas == null ? 0 : removidas;
    }
}
