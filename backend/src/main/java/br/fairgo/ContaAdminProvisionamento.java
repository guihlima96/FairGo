package br.fairgo;

import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Provisionamento e manutenção local segura de contas administrativas. */
@Service
class ContaAdminProvisionamento {
    private static final Pattern IDENTIFICADOR = Pattern.compile("[a-z0-9][a-z0-9._-]{1,63}");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final Pattern SENHA_SEM_ESPACOS = Pattern.compile("^[^\\p{IsWhite_Space}\\uFEFF]{8,64}$");

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PasswordEncoder senhas;

    ContaAdminProvisionamento(JdbcTemplate db, TransactionTemplate tx, PasswordEncoder senhas) {
        this.db = db;
        this.tx = tx;
        this.senhas = senhas;
    }

    UUID criar(String identificador, String nome, String email, String senha) {
        String idLimpo = identificador == null ? "" : identificador.strip();
        if (!IDENTIFICADOR.matcher(idLimpo).matches()) {
            throw new IllegalArgumentException("Identificador administrativo inválido.");
        }
        String nomeLimpo = nome == null ? "" : nome.strip();
        if (nomeLimpo.isEmpty() || nomeLimpo.length() > 160) {
            throw new IllegalArgumentException("Nome administrativo inválido.");
        }
        String emailNormalizado = validarEmail(email);
        validarSenha(senha);
        String hash = senhas.encode(senha);
        UUID id = UUID.randomUUID();
        tx.executeWithoutResult(status -> db.update("""
                INSERT INTO contas_admin (id, identificador, nome, email, senha_hash, ativo)
                VALUES (?, ?, ?, ?, ?, true)
                """, id, idLimpo, nomeLimpo, emailNormalizado, hash));
        return id;
    }

    void redefinirSenha(String email, String novaSenha) {
        String emailNormalizado = validarEmail(email);
        validarSenha(novaSenha);
        String hash = senhas.encode(novaSenha);
        tx.executeWithoutResult(status -> {
            var ids = db.queryForList("""
                    UPDATE contas_admin SET senha_hash = ?, atualizado_em = clock_timestamp()
                    WHERE email = ? RETURNING id
                    """, UUID.class, hash, emailNormalizado);
            if (ids.isEmpty()) throw new IllegalArgumentException("Conta administrativa não encontrada.");
            db.update("DELETE FROM sessoes_admin WHERE admin_id = ?", ids.getFirst());
        });
    }

    void definirAtivo(String email, boolean ativo) {
        String emailNormalizado = validarEmail(email);
        tx.executeWithoutResult(status -> {
            var ids = db.queryForList("""
                    UPDATE contas_admin SET ativo = ?, atualizado_em = clock_timestamp()
                    WHERE email = ? RETURNING id
                    """, UUID.class, ativo, emailNormalizado);
            if (ids.isEmpty()) throw new IllegalArgumentException("Conta administrativa não encontrada.");
            if (!ativo) {
                db.update("DELETE FROM sessoes_admin WHERE admin_id = ?", ids.getFirst());
            }
        });
    }

    private static String validarEmail(String email) {
        if (email == null) throw new IllegalArgumentException("E-mail administrativo inválido.");
        String normalizado = EmailCadastro.normalizar(email);
        if (normalizado.length() > 254 || !EMAIL.matcher(normalizado).matches()) {
            throw new IllegalArgumentException("E-mail administrativo inválido.");
        }
        return normalizado;
    }

    private static void validarSenha(String senha) {
        if (senha == null || !SENHA_SEM_ESPACOS.matcher(senha).matches()) {
            throw new IllegalArgumentException("A senha deve ter entre 8 e 64 caracteres sem espaços.");
        }
    }
}
