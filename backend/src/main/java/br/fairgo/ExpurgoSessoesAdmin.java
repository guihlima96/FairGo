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
 * Expurgo periódico em lotes das sessões administrativas expiradas.
 * Bloqueia a conta administrativa (contas_admin FOR UPDATE SKIP LOCKED) antes de remover
 * sessões expiradas, preservando todas as sessões válidas.
 */
@Component
@EnableConfigurationProperties(PoliticaExpurgoSessoesAdmin.class)
class ExpurgoSessoesAdmin {
    static final int MAX_LOTES_POR_CICLO = 50;

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PoliticaExpurgoSessoesAdmin politica;

    ExpurgoSessoesAdmin(JdbcTemplate db, TransactionTemplate tx, PoliticaExpurgoSessoesAdmin politica) {
        this.db = db;
        this.tx = tx;
        this.politica = politica;
    }

    @Scheduled(fixedDelayString = "${fairgo.admin.sessao.expurgo.intervalo-segundos:300}000",
               initialDelayString = "${fairgo.admin.sessao.expurgo.atraso-inicial-segundos:60}000")
    void executarAgendado() {
        if (!politica.habilitado()) return;
        executarCiclo();
    }

    int executarCiclo() {
        int total = 0;
        for (int i = 0; i < MAX_LOTES_POR_CICLO; i++) {
            int lote = expurgarLote();
            total += lote;
            if (lote < politica.lote()) break;
        }
        return total;
    }

    int expurgarLote() {
        List<UUID> contas = db.queryForList("""
                SELECT DISTINCT admin_id
                FROM sessoes_admin
                WHERE expira_em <= clock_timestamp()
                ORDER BY admin_id
                LIMIT ?
                """, UUID.class, politica.lote());
        if (contas.isEmpty()) return 0;
        Integer removidas = tx.execute(status -> {
            UUID[] candidatas = contas.toArray(UUID[]::new);
            List<UUID> bloqueadas = db.query(con -> {
                var ps = con.prepareStatement("""
                        SELECT id FROM contas_admin
                        WHERE id = ANY (?)
                        ORDER BY id
                        FOR UPDATE SKIP LOCKED
                        """);
                ps.setArray(1, con.createArrayOf("uuid", candidatas));
                return ps;
            }, (rs, n) -> rs.getObject(1, UUID.class));
            if (bloqueadas.isEmpty()) return 0;
            UUID[] contasBloqueadas = bloqueadas.toArray(UUID[]::new);
            return db.update(con -> {
                var ps = con.prepareStatement("""
                        DELETE FROM sessoes_admin s
                        WHERE s.admin_id = ANY (?)
                          AND s.digest IN (
                              SELECT s2.digest FROM sessoes_admin s2
                              WHERE s2.admin_id = ANY (?)
                                AND s2.expira_em <= clock_timestamp()
                              ORDER BY s2.admin_id, s2.digest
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
