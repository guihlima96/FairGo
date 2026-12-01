package br.fairgo;

import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * Limita as sessões Driver vigentes. Deve ser chamado na transação que já bloqueou a linha da conta
 * (contas_driver FOR UPDATE) e acabou de inserir a nova sessão, o que serializa logins da mesma conta.
 */
@Component
@EnableConfigurationProperties(PoliticaSessao.class)
class LimiteSessoes {
    private final JdbcTemplate db;
    private final PoliticaSessao politica;

    LimiteSessoes(JdbcTemplate db, PoliticaSessao politica) {
        this.db = db;
        this.politica = politica;
    }

    /**
     * Mantém a sessão nova e as (maximo-1) outras de maior expiração. Desempate: expira_em e, se igual,
     * digest, ambos decrescentes; as demais, as de expiração mais antiga, são revogadas.
     */
    int aparar(UUID usuario, String digestNovo) {
        return db.update("""
                DELETE FROM sessoes_driver WHERE digest IN (
                    SELECT digest FROM sessoes_driver WHERE usuario_id=? AND digest<>?
                    ORDER BY expira_em DESC, digest DESC OFFSET ?)
                """, usuario, digestNovo, politica.maximo() - 1);
    }
}
