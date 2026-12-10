package br.fairgo;

import java.util.Locale;
import java.util.UUID;
import java.security.SecureRandom;
import org.springframework.core.io.ClassPathResource;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.jdbc.datasource.init.ResourceDatabasePopulator;
import org.springframework.transaction.support.TransactionTemplate;
import static org.junit.jupiter.api.Assertions.assertEquals;

/** Acesso ao PostgreSQL descartável (nome terminado em _test) usado pelos testes de integração JUnit. */
final class BancoTeste {
    private BancoTeste() {}

    static JdbcTemplate preparar() {
        var fonte = new DriverManagerDataSource(System.getenv("FAIRGO_DB_URL"),
                System.getenv("FAIRGO_DB_USER"), System.getenv("FAIRGO_DB_PASSWORD"));
        var banco = new JdbcTemplate(fonte);
        assertEquals(System.getenv("PGDATABASE"), banco.queryForObject("SELECT current_database()", String.class));
        new ResourceDatabasePopulator(
                new ClassPathResource("schema.sql"),
                new ClassPathResource("validacao.sql"),
                new ClassPathResource("driver.sql"),
                new ClassPathResource("identidade.sql"),
                new ClassPathResource("admin_auth.sql")).execute(fonte);
        return banco;
    }

    static TransactionTemplate transacao(JdbcTemplate db) {
        return new TransactionTemplate(new DataSourceTransactionManager(db.getDataSource()));
    }

    /** Cria motorista e conta fictícios; hash fixo "fixture". Retorna o UUID do titular. */
    static UUID motorista(JdbcTemplate db, String email) {
        UUID id = UUID.randomUUID();
        db.update("INSERT INTO usuarios(id,nome,email,perfil) VALUES (?,'Teste',?,'MOTORISTA')", id, email);
        String cpf = String.format(Locale.ROOT, "%011d", new SecureRandom().nextLong(100_000_000_000L));
        db.update("INSERT INTO contas_driver(usuario_id,cpf,celular,senha_hash) VALUES (?,?,'+5511999990000','fixture')",
                id, cpf);
        return id;
    }

    static void removerMotorista(JdbcTemplate db, UUID id) {
        db.update("DELETE FROM sessoes_driver WHERE usuario_id=?", id);
        db.update("DELETE FROM contas_driver WHERE usuario_id=?", id);
        db.update("DELETE FROM usuarios WHERE id=?", id);
    }

    static void limparChave(JdbcTemplate db, String chave) {
        db.update("DELETE FROM limites_driver WHERE chave=?", TokenOpaco.hash(chave));
    }
}
