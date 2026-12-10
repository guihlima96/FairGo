package br.fairgo;

import java.security.Principal;
import java.time.Duration;
import java.util.UUID;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.NO_CONTENT;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@RestController
@RequestMapping("/api/admin/auth")
class AutenticacaoAdmin {
    static final String COOKIE_SESSAO = "FAIRGO_ADMIN_SESSAO";
    static final String CABECALHO_CONTEXTO = "X-FairGo-Admin-Contexto";
    private static final Duration VALIDADE_SESSAO = Duration.ofHours(8);

    record Login(@NotBlank @Email @Size(max = 254) String email,
                 @NotBlank @Size(max = 128) String senha) {
        @Override public String toString() { return "Login[protegido]"; }
    }
    record Sessao(String identificador, String nome, String email, String contexto) {}
    private record Conta(UUID id, String identificador, String nome, String email, String hash, boolean ativo) {}

    private final JdbcTemplate db;
    private final TransactionTemplate tx;
    private final PasswordEncoder senhas;
    private final String hashFicticio;
    private final TentativasLoginAdmin tentativas;
    private final boolean producao;

    AutenticacaoAdmin(JdbcTemplate db, TransactionTemplate tx, PasswordEncoder senhas,
                      TentativasLoginAdmin tentativas,
                      @Value("${fairgo.producao:false}") boolean producao) {
        this.db = db;
        this.tx = tx;
        this.senhas = senhas;
        this.hashFicticio = senhas.encode(UUID.randomUUID().toString());
        this.tentativas = tentativas;
        this.producao = producao;
    }

    @PostMapping("/login")
    public Sessao entrar(@Valid @RequestBody Login dados, HttpServletRequest req, HttpServletResponse res) {
        String origem = req.getRemoteAddr();
        tentativas.limitarOrigem(origem);
        String email = EmailCadastro.normalizar(dados.email());
        var contas = db.query("""
                SELECT id, identificador, nome, email, senha_hash, ativo
                FROM contas_admin WHERE email = ?
                """, (rs, n) -> new Conta(
                rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                rs.getString(4), rs.getString(5), rs.getBoolean(6)), email);
        Conta conta = contas.isEmpty() ? null : contas.getFirst();
        var reserva = tentativas.reservar(origem, conta == null ? email : conta.id().toString());
        boolean valido = conta != null && conta.ativo();
        if (!senhas.matches(dados.senha(), valido ? conta.hash() : hashFicticio) || !valido) {
            throw new ResponseStatusException(UNAUTHORIZED);
        }
        UUID contexto = UUID.randomUUID();
        String token = tx.execute(status -> {
            var atuais = db.query("""
                    SELECT senha_hash, ativo FROM contas_admin WHERE id = ? FOR UPDATE
                    """, (rs, n) -> new Object[] { rs.getString(1), rs.getBoolean(2) }, conta.id());
            if (atuais.isEmpty() || !Boolean.TRUE.equals(atuais.getFirst()[1])
                    || !conta.hash().equals(atuais.getFirst()[0])) {
                throw new ResponseStatusException(UNAUTHORIZED);
            }
            tentativas.sucesso(reserva);
            String segredo = TokenOpaco.gerar("adm_");
            db.update("""
                    INSERT INTO sessoes_admin (digest, admin_id, contexto, expira_em)
                    VALUES (?, ?, ?, clock_timestamp() + interval '8 hours')
                    """, TokenOpaco.hash(segredo), conta.id(), contexto);
            return segredo;
        });
        res.addHeader(HttpHeaders.SET_COOKIE, cookieSessao(token, VALIDADE_SESSAO, producao || req.isSecure()).toString());
        return new Sessao(conta.identificador(), conta.nome(), conta.email(), contexto.toString());
    }

    @GetMapping("/sessao")
    public Sessao sessao(Principal admin, HttpServletRequest req) {
        if (admin == null) throw new ResponseStatusException(UNAUTHORIZED);
        String token = extrairCookie(req);
        if (token == null || !token.matches("adm_[0-9a-f]{64}")) throw new ResponseStatusException(UNAUTHORIZED);
        var sessoes = db.query("""
                SELECT c.identificador, c.nome, c.email, s.contexto::text
                FROM sessoes_admin s
                JOIN contas_admin c ON c.id = s.admin_id
                WHERE s.digest = ? AND s.expira_em > clock_timestamp() AND c.ativo
                """, (rs, n) -> new Sessao(rs.getString(1), rs.getString(2), rs.getString(3), rs.getString(4)),
                TokenOpaco.hash(token));
        if (sessoes.isEmpty()) throw new ResponseStatusException(UNAUTHORIZED);
        return sessoes.getFirst();
    }

    @PostMapping("/logout")
    @ResponseStatus(NO_CONTENT)
    public void sair(HttpServletRequest req, HttpServletResponse res) {
        String token = extrairCookie(req);
        if (token != null && token.matches("adm_[0-9a-f]{64}")) {
            db.update("DELETE FROM sessoes_admin WHERE digest = ?", TokenOpaco.hash(token));
        }
        res.addHeader(HttpHeaders.SET_COOKIE, cookieSessao("", Duration.ZERO, producao || req.isSecure()).toString());
    }

    @ExceptionHandler(br.fairgo.seguranca.DerivacaoLimitada.Saturada.class)
    @ResponseStatus(TOO_MANY_REQUESTS)
    void criptografiaOcupada() {}

    static String extrairCookie(HttpServletRequest req) {
        Cookie[] cookies = req.getCookies();
        if (cookies == null) return null;
        for (Cookie cookie : cookies) {
            if (COOKIE_SESSAO.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }

    private static ResponseCookie cookieSessao(String valor, Duration maxAge, boolean secure) {
        return ResponseCookie.from(COOKIE_SESSAO, valor)
                .httpOnly(true)
                .sameSite("Lax")
                .path("/api/admin")
                .maxAge(maxAge)
                .secure(secure)
                .build();
    }
}
