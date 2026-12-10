package br.fairgo;

import br.fairgo.seguranca.DerivacaoLimitada;
import java.util.UUID;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

@EnabledIfEnvironmentVariable(named = "PGDATABASE", matches = ".*_test$")
class AdminAuthTest {
    private static JdbcTemplate db;
    private static TransactionTemplate tx;
    private static PasswordEncoder senhas;

    @BeforeAll
    static void preparar() {
        db = BancoTeste.preparar();
        tx = BancoTeste.transacao(db);
        senhas = new DerivacaoLimitada(new Pbkdf2PasswordEncoder("", 16, 600000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256), 2);
    }

    @Test
    void criaAdminNormalizaEmailExigeUnicidadeERevogaSessoesNaRedefinicao() {
        var prov = new ContaAdminProvisionamento(db, tx, senhas);
        String suf = UUID.randomUUID().toString().substring(0, 8);
        String ident = "adm-" + suf;
        String email = "Admin." + suf + "@FairGo.local";
        UUID id = prov.criar(ident, "Operador Teste", email, "SenhaForte!123");
        try {
            assertThrows(DuplicateKeyException.class, () ->
                    prov.criar("outro-" + suf, "Outro", email.toLowerCase(), "SenhaForte!123"));
            assertThrows(IllegalArgumentException.class, () ->
                    prov.criar("fraco-" + suf, "Fraco", "fraco-" + suf + "@fairgo.local", "curta"));
            assertThrows(IllegalArgumentException.class, () ->
                    prov.criar("espaco-" + suf, "Espaco", "esp-" + suf + "@fairgo.local", "Senha Com Espaco"));

            String digest = TokenOpaco.hash(TokenOpaco.gerar("adm_"));
            db.update("""
                    INSERT INTO sessoes_admin (digest, admin_id, contexto, expira_em)
                    VALUES (?, ?, ?, clock_timestamp() + interval '8 hours')
                    """, digest, id, UUID.randomUUID());
            assertEquals(1, db.queryForObject("SELECT count(*) FROM sessoes_admin WHERE admin_id = ?",
                    Integer.class, id));

            prov.redefinirSenha(email, "NovaSenhaForte!456");
            assertEquals(0, db.queryForObject("SELECT count(*) FROM sessoes_admin WHERE admin_id = ?",
                    Integer.class, id));
            String hashAtual = db.queryForObject("SELECT senha_hash FROM contas_admin WHERE id = ?",
                    String.class, id);
            assertTrue(senhas.matches("NovaSenhaForte!456", hashAtual));

            db.update("""
                    INSERT INTO sessoes_admin (digest, admin_id, contexto, expira_em)
                    VALUES (?, ?, ?, clock_timestamp() + interval '8 hours')
                    """, digest, id, UUID.randomUUID());
            prov.definirAtivo(email, false);
            assertEquals(0, db.queryForObject("SELECT count(*) FROM sessoes_admin WHERE admin_id = ?",
                    Integer.class, id));
            assertFalse(db.queryForObject("SELECT ativo FROM contas_admin WHERE id = ?", Boolean.class, id));
        } finally {
            db.update("DELETE FROM sessoes_admin WHERE admin_id = ?", id);
            db.update("DELETE FROM contas_admin WHERE id = ?", id);
        }
    }

    @Test
    void limitaTentativasDeLoginAdminEDevolveNoSucesso() {
        var politica = new PoliticaLoginAdmin(
                new PoliticaLoginAdmin.Cota(30, 900),
                new PoliticaLoginAdmin.Cota(2, 900),
                new PoliticaLoginAdmin.Cota(4, 900),
                new PoliticaLoginAdmin.Cota(300, 60));
        var tentativas = new TentativasLoginAdmin(new ControleTentativas(db), politica);
        String ip = "198.51.100." + (int) (System.nanoTime() % 200 + 10);
        String conta = "conta-" + UUID.randomUUID();
        try {
            var r1 = tentativas.reservar(ip, conta);
            tentativas.sucesso(r1);
            var r2 = tentativas.reservar(ip, conta);
            var r3 = tentativas.reservar(ip, conta);
            assertNotNull(r2);
            assertNotNull(r3);
            assertThrows(ResponseStatusException.class, () -> tentativas.reservar(ip, conta));
        } finally {
            BancoTeste.limparChave(db, "admin-login-ip:" + ip);
            BancoTeste.limparChave(db, "admin-login-par:" + ip + ":" + conta);
            BancoTeste.limparChave(db, "admin-login-conta:" + conta);
            BancoTeste.limparChave(db, "admin-login-global");
        }
    }

    @Test
    void expurgaSessoesExpiradasPreservandoSessoesValidas() {
        var prov = new ContaAdminProvisionamento(db, tx, senhas);
        String suf = UUID.randomUUID().toString().substring(0, 8);
        UUID id = prov.criar("exp-" + suf, "Expurgo Admin", "exp-" + suf + "@fairgo.local", "SenhaExp!123");
        String expirada = TokenOpaco.hash(TokenOpaco.gerar("adm_"));
        String valida = TokenOpaco.hash(TokenOpaco.gerar("adm_"));
        try {
            db.update("""
                    INSERT INTO sessoes_admin (digest, admin_id, contexto, expira_em)
                    VALUES (?, ?, ?, clock_timestamp() - interval '1 minute')
                    """, expirada, id, UUID.randomUUID());
            db.update("""
                    INSERT INTO sessoes_admin (digest, admin_id, contexto, expira_em)
                    VALUES (?, ?, ?, clock_timestamp() + interval '8 hours')
                    """, valida, id, UUID.randomUUID());

            var expurgo = new ExpurgoSessoesAdmin(db, tx, new PoliticaExpurgoSessoesAdmin(true, 50, 300, 60));
            assertTrue(expurgo.executarCiclo() >= 1);
            assertEquals(0, db.queryForObject("SELECT count(*) FROM sessoes_admin WHERE digest = ?",
                    Integer.class, expirada));
            assertEquals(1, db.queryForObject("SELECT count(*) FROM sessoes_admin WHERE digest = ?",
                    Integer.class, valida));
        } finally {
            db.update("DELETE FROM sessoes_admin WHERE admin_id = ?", id);
            db.update("DELETE FROM contas_admin WHERE id = ?", id);
        }
    }
}
