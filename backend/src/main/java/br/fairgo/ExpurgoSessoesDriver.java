package br.fairgo;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Expurgo periódico em lotes das sessões legadas vencidas e famílias rotativas vencidas.
 * Preserva famílias ativas e todas as credenciais consumidas (atual=false) necessárias à
 * detecção de reutilização. Usa SKIP LOCKED na mesma ordem de bloqueio (sessoes_driver +
 * contas_driver) para evitar contenção e deadlocks com login, renovação, logout e recuperação.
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
        Integer removidas = tx.execute(status -> db.update("""
                DELETE FROM sessoes_driver s
                WHERE s.digest IN (
                    SELECT s2.digest
                    FROM sessoes_driver s2
                    JOIN contas_driver c ON c.usuario_id = s2.usuario_id
                    WHERE (
                        (s2.expira_em <= clock_timestamp()
                         AND NOT EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s2.digest))
                        OR EXISTS (SELECT 1 FROM renovacoes_driver r
                                   WHERE r.sessao = s2.digest AND r.atual AND r.renovacao_ate <= clock_timestamp())
                        OR (EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s2.digest)
                            AND NOT EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao = s2.digest AND r.atual))
                    )
                    ORDER BY s2.usuario_id, s2.digest
                    LIMIT ?
                    FOR UPDATE OF s2, c SKIP LOCKED
                )
                """, politica.lote()));
        return removidas == null ? 0 : removidas;
    }
}
