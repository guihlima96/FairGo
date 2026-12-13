package br.fairgo;

import java.security.Principal;
import java.util.*;
import br.fairgo.seguranca.VerificadorCredencial;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

/**
 * Orquestração de autenticação e encerramento de sessão para contas Driver.
 */
@Service
class AutenticacaoDriver {
    record Credencial(UUID id, String hash) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final VerificadorCredencial verificador;
    private final TentativasDriver tentativas;
    private final SessoesDriver sessoes;

    AutenticacaoDriver(JdbcTemplate db, TransactionTemplate tx, VerificadorCredencial verificador,
                       TentativasDriver tentativas, SessoesDriver sessoes) {
        this.db = db;
        this.tx = tx;
        this.verificador = verificador;
        this.tentativas = tentativas;
        this.sessoes = sessoes;
    }

    SessoesDriver.Credenciais autenticar(String identificador, String senha, String origem, boolean rotativa) {
        if (rotativa && !sessoes.rotativaHabilitada()) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        tentativas.limitarOrigemLogin(origem);
        String login = identificador.strip().toLowerCase(Locale.ROOT);
        String coluna = login.contains("@") ? "u.email" : "u.id";
        Object valor = login;
        if (coluna.equals("u.id")) {
            try { valor = UUID.fromString(login); }
            catch (IllegalArgumentException ex) { valor = null; }
        }
        var contas = db.query("SELECT u.id,c.senha_hash FROM usuarios u JOIN contas_driver c ON c.usuario_id=u.id "
                + "WHERE u.perfil='MOTORISTA' AND " + coluna + "=?",
                (rs, n) -> new Credencial(rs.getObject(1, UUID.class), rs.getString(2)), valor);
        Credencial conta = contas.isEmpty() ? null : contas.get(0);
        var reserva = tentativas.reservarLogin(origem, conta == null ? login : conta.id().toString());
        if (!verificador.conferir(senha, conta == null ? null : conta.hash()))
            throw new ResponseStatusException(UNAUTHORIZED);
        return tx.execute(status -> {
            // Serializa emissão de sessão e troca de senha.
            String atual = db.queryForObject("SELECT senha_hash FROM contas_driver WHERE usuario_id=? FOR UPDATE",
                    String.class, conta.id());
            if (!conta.hash().equals(atual)) throw new ResponseStatusException(UNAUTHORIZED);
            tentativas.sucesso(reserva);
            return sessoes.emitir(conta.id(), rotativa);
        });
    }

    void encerrarSessao(String token, Principal titular) {
        if (token == null || titular == null) throw new ResponseStatusException(UNAUTHORIZED);
        final UUID id;
        try { id = UUID.fromString(titular.getName()); }
        catch (IllegalArgumentException ex) { throw new ResponseStatusException(UNAUTHORIZED); }
        sessoes.revogar(id, token);
    }
}
