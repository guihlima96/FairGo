package br.fairgo;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@Service
class SessoesDriver {
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Credenciais(String token, Instant expiraEm, String renovacao, Instant renovacaoExpiraEm) {
        @Override public String toString() { return "Credenciais[protegidas]"; }
    }

    static final int MIN_ACESSO_SEGUNDOS = 60;
    static final int MAX_ACESSO_SEGUNDOS = 86_400;
    static final int MIN_RENOVACAO_DIAS = 1;
    static final int MAX_RENOVACAO_DIAS = 365;

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final LimiteSessoes limite;
    private final int segundos;
    private final int dias;

    SessoesDriver(JdbcTemplate db, TransactionTemplate tx, LimiteSessoes limite,
            @Value("${fairgo.sessao.acesso-segundos:0}") int segundos,
            @Value("${fairgo.sessao.renovacao-dias:0}") int dias) {
        if ((segundos != 0 || dias != 0) && (segundos < MIN_ACESSO_SEGUNDOS || segundos > MAX_ACESSO_SEGUNDOS
                || dias < MIN_RENOVACAO_DIAS || dias > MAX_RENOVACAO_DIAS || segundos > dias * 86400L))
            throw new IllegalArgumentException("Prazos de credenciais inválidos");
        this.db = db;
        this.tx = tx;
        this.limite = limite;
        this.segundos = segundos;
        this.dias = dias;
    }

    boolean rotativaHabilitada() {
        return segundos > 0;
    }

    // O login já bloqueou a conta e reconferiu a senha na mesma transação.
    Credenciais emitir(UUID conta, boolean persistente) {
        if (persistente && segundos == 0) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        db.update("""
                DELETE FROM sessoes_driver s WHERE usuario_id=? AND
                ((expira_em<=clock_timestamp() AND NOT EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao=s.digest))
                 OR EXISTS (SELECT 1 FROM renovacoes_driver r WHERE r.sessao=s.digest AND atual AND renovacao_ate<=clock_timestamp()))
                """, conta);
        String token = TokenOpaco.gerar(persistente ? "familia_" : "drv_");
        String familia = TokenOpaco.hash(token);
        // Separa emissão (emitida_em), última atividade e validade legada (expira_em).
        Instant fim = db.queryForObject("""
                INSERT INTO sessoes_driver(digest,usuario_id,expira_em,emitida_em,ultima_atividade_em)
                VALUES (?,?,CASE WHEN ? THEN clock_timestamp() ELSE clock_timestamp()+interval '8 hours' END,
                        clock_timestamp(),clock_timestamp())
                RETURNING expira_em
                """, Timestamp.class, familia, conta, persistente).toInstant();
        limite.aparar(conta, familia);
        return persistente ? par(familia) : new Credenciais(token, fim, null, null);
    }

    private Credenciais par(String familia) {
        String acesso = TokenOpaco.gerar("drv_");
        String renovacao = TokenOpaco.gerar("rfr_");
        return db.queryForObject("""
                INSERT INTO renovacoes_driver(digest,sessao,acesso,acesso_ate,renovacao_ate,atual)
                VALUES (?,?,?,clock_timestamp()+? * interval '1 second',clock_timestamp()+? * interval '1 day',true)
                RETURNING acesso_ate,renovacao_ate
                """, (rs,n) -> new Credenciais(acesso, rs.getTimestamp(1).toInstant(),
                        renovacao, rs.getTimestamp(2).toInstant()), TokenOpaco.hash(renovacao), familia,
                TokenOpaco.hash(acesso), segundos, dias);
    }

    Credenciais renovar(String token) {
        if (segundos == 0) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        String digest = TokenOpaco.hash(token);
        var resultado = tx.execute(status -> {
            var contas = db.queryForList("""
                    SELECT c.usuario_id FROM contas_driver c JOIN sessoes_driver s ON s.usuario_id=c.usuario_id
                    JOIN renovacoes_driver r ON r.sessao=s.digest WHERE r.digest=? FOR UPDATE OF c
                    """, UUID.class, digest);
            if (contas.isEmpty()) return null;
            var familias = db.queryForList("""
                    UPDATE renovacoes_driver SET atual=false WHERE digest=? AND atual AND renovacao_ate>clock_timestamp()
                    RETURNING sessao
                    """, String.class, digest);
            if (!familias.isEmpty()) {
                String sessao = familias.getFirst();
                db.update("UPDATE sessoes_driver SET ultima_atividade_em=clock_timestamp() WHERE digest=?", sessao);
                return par(sessao);
            }
            db.update("DELETE FROM sessoes_driver WHERE digest=(SELECT sessao FROM renovacoes_driver WHERE digest=?)", digest);
            return null;
        });
        // Rejeitar fora da transação permite confirmar a revogação por reutilização.
        if (resultado == null) throw new ResponseStatusException(UNAUTHORIZED);
        return resultado;
    }

    void revogar(UUID titular, String acesso) {
        String digest = TokenOpaco.hash(acesso);
        tx.executeWithoutResult(status -> {
            db.queryForList("SELECT usuario_id FROM contas_driver WHERE usuario_id=? FOR UPDATE", UUID.class, titular);
            db.update("""
                    DELETE FROM sessoes_driver WHERE usuario_id=? AND
                    (digest=? OR digest=(SELECT sessao FROM renovacoes_driver WHERE acesso=?))
                    """, titular, digest, digest);
        });
    }
}
