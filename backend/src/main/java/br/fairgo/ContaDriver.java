package br.fairgo;

import java.security.Principal;
import java.time.Instant;
import java.util.*;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.hibernate.validator.constraints.br.CPF;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/driver")
class ContaDriver {
    private static final String SENHA_SEM_ESPACOS = "[^\\p{IsWhite_Space}\\uFEFF]*";
    record Cadastro(@NotBlank @Size(max=160) String nome, @NotBlank @CPF String cpf,
                    @NotBlank @Pattern(regexp="(?:[+]55 ?)?(?:[(][1-9][0-9][)]|[1-9][0-9]) ?9[0-9]{4}-?[0-9]{4}") String celular,
                    @NotBlank @Email @Size(max=254) String email, @NotBlank @Size(min=8,max=32) @Pattern(regexp=SENHA_SEM_ESPACOS, message="A senha não pode conter espaços.") String senha) {}
    record Login(@NotBlank @Size(max=254) String identificador, @NotBlank @Size(max=128) String senha) {}
    record Pedido(@NotBlank @Email @Size(max=254) String email) {}
    record Redefinicao(@NotNull @Pattern(regexp="rec_[0-9a-f]{64}") String token,
                       @NotBlank @Size(min=8,max=32) @Pattern(regexp=SENHA_SEM_ESPACOS, message="A senha não pode conter espaços.") String novaSenha) {
        @Override public String toString() { return "Redefinicao[protegida]"; }
    }
    record MinhaConta(UUID id, String nome, String email, String situacao, String cpf, String celular,
                      boolean nomeVerificado, boolean emailVerificado, boolean celularVerificado,
                      boolean jaAprovado) {}


    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PasswordEncoder senhas;
    private final RecuperacaoDriver recuperacao;
    private final EntregaDriver entrega;
    private final TentativasDriver tentativas;
    private final AutenticacaoDriver autenticacao;

    ContaDriver(JdbcTemplate db, TransactionTemplate tx, PasswordEncoder senhas, RecuperacaoDriver recuperacao,
                TentativasDriver tentativas, EntregaDriver entrega, AutenticacaoDriver autenticacao) {
        this.autenticacao = autenticacao;
        this.entrega = entrega;
        this.db = db;
        this.tx = tx;
        this.senhas = senhas;
        this.recuperacao = recuperacao;
        this.tentativas = tentativas;
    }

    @PostMapping("/contas")
    @ResponseStatus(CREATED)
    public ResultadoCadastro cadastrar(@Valid @RequestBody Cadastro dados, HttpServletRequest req) {
        tentativas.limitarOrigem("cadastro:" + req.getRemoteAddr(), 20);
        String cpf = dados.cpf().replace(".", "").replace("-", "");
        if (!cpf.matches("[0-9]{11}")) throw new ResponseStatusException(BAD_REQUEST);
        String celular = dados.celular().replaceAll("[^0-9]", "");
        String telefone = celular.length() == 11 ? "+55" + celular : "+" + celular;
        String email = EmailCadastro.normalizar(dados.email());
        String hash = senhas.encode(dados.senha());
        UUID id = UUID.randomUUID();
        try {
            tx.executeWithoutResult(status -> {
                db.update("INSERT INTO usuarios(id,nome,email,perfil) VALUES (?,?,?,'MOTORISTA')",
                        id, dados.nome().strip(), email);
                db.update("INSERT INTO contas_driver(usuario_id,cpf,celular,senha_hash) VALUES (?,?,?,?)",
                        id, cpf, telefone, hash);
            });
        } catch (DuplicateKeyException ex) {
            throw new ResponseStatusException(CONFLICT);
        }
        return new ResultadoCadastro(id, "PENDENTE");
    }

    @PostMapping("/sessoes")
    public SessoesDriver.Credenciais entrar(@Valid @RequestBody Login dados, HttpServletRequest req) {
        var modos = Collections.list(req.getHeaders("FairGo-Sessao"));
        if (modos.size() > 1) throw new ResponseStatusException(BAD_REQUEST);
        boolean rotativa = modos.size() == 1;
        if (rotativa && !"rotativa".equals(modos.getFirst())) throw new ResponseStatusException(BAD_REQUEST);
        return autenticacao.autenticar(dados.identificador(), dados.senha(), req.getRemoteAddr(), rotativa);
    }

    @GetMapping("/me")
    public MinhaConta minhaConta(Principal titular) {
        return db.queryForObject("""
                SELECT u.id,u.nome,u.email,u.situacao,c.cpf,c.celular,i.verificada AS nome_verificado,
                       c.email_verificado,c.celular_verificado,
                       (u.situacao = 'APROVADO' OR EXISTS (
                           SELECT 1 FROM decisoes_cadastro d WHERE d.motorista_id=u.id AND d.situacao='APROVADO'
                       )) AS ja_aprovado
                FROM usuarios u JOIN contas_driver c ON c.usuario_id=u.id
                JOIN identidade_motorista_atual i ON i.id=u.id WHERE u.id=?
                """, (rs, n) -> new MinhaConta(rs.getObject("id", UUID.class), rs.getString("nome"),
                        rs.getString("email"), rs.getString("situacao"), rs.getString("cpf"), rs.getString("celular"),
                        rs.getBoolean("nome_verificado"), rs.getBoolean("email_verificado"),
                        rs.getBoolean("celular_verificado"), rs.getBoolean("ja_aprovado")),
                UUID.fromString(titular.getName()));
    }

    @DeleteMapping("/sessoes/atual")
    @ResponseStatus(NO_CONTENT)
    public void sair(HttpServletRequest req, Principal titular) {
        autenticacao.encerrarSessao(
                CabecalhoAutorizacao.extrair(req, "Bearer", "drv_[0-9a-f]{64}"),
                titular);
    }

    @PostMapping("/recuperacao")
    @ResponseStatus(ACCEPTED)
    public void solicitar(@Valid @RequestBody Pedido pedido, HttpServletRequest req) {
        tentativas.limitarOrigem("recuperacao-ip:" + req.getRemoteAddr(), 15);
        entrega.solicitarRecuperacao(pedido.email());
    }

    @PostMapping("/recuperacao/confirmacao")
    @ResponseStatus(NO_CONTENT)
    public void redefinir(@Valid @RequestBody Redefinicao dados, HttpServletRequest req) {
        tentativas.limitarOrigem("redefinir-ip:" + req.getRemoteAddr(), 15);
        if (!recuperacao.redefinir(dados.token(), dados.novaSenha())) throw new ResponseStatusException(BAD_REQUEST);
    }

    @ExceptionHandler(br.fairgo.seguranca.DerivacaoLimitada.Saturada.class)
    @ResponseStatus(TOO_MANY_REQUESTS)
    void criptografiaOcupada() {}

}
