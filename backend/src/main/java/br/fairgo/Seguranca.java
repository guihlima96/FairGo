package br.fairgo;

import java.io.IOException;
import java.util.List;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
class Seguranca {
    private static final String CSP_ADMIN =
            "default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob:; "
                    + "connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; form-action 'self'";

    private record SessaoAutenticada(String identificador, String contexto) {}

    @Bean
    SecurityFilterChain api(HttpSecurity http, JdbcTemplate db, TentativasAdmin tentativas,
                            @Value("${fairgo.admin.token-legado.habilitado:false}") boolean tokenLegadoHabilitado,
                            @Value("${fairgo.producao:false}") boolean producao)
            throws Exception {
        if (producao && tokenLegadoHabilitado) {
            throw new IllegalStateException("Credenciais administrativas legadas não podem ser habilitadas em produção.");
        }
        var rotasAuth = PathPatternRequestMatcher.withDefaults().matcher("/api/admin/auth/**");
        var autenticacao = filtroAutenticacao(db, tentativas, tokenLegadoHabilitado);

        var emissaoCsrf = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                CsrfToken csrf = (CsrfToken) req.getAttribute(CsrfToken.class.getName());
                if (csrf != null) csrf.getToken();
                chain.doFilter(req, res);
            }
        };

        var repositorioCsrf = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repositorioCsrf.setCookiePath("/");
        repositorioCsrf.setCookieCustomizer(c -> {
            c.sameSite("Lax");
            if (producao) c.secure(true);
        });
        var handlerCsrf = new CsrfTokenRequestAttributeHandler();
        handlerCsrf.setCsrfRequestAttributeName(null);

        return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.csrfTokenRepository(repositorioCsrf)
                        .csrfTokenRequestHandler(handlerCsrf)
                        .ignoringRequestMatchers(req -> !rotasAuth.matches(req)
                                && req.getHeader("Authorization") != null
                                && AutenticacaoAdmin.extrairCookie(req) == null))
                .requestCache(c -> c.disable())
                .headers(h -> h
                        .contentSecurityPolicy(csp -> csp.policyDirectives(CSP_ADMIN))
                        .referrerPolicy(r -> r.policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.NO_REFERRER))
                        .frameOptions(f -> f.deny())
                        .contentTypeOptions(Customizer.withDefaults())
                        .cacheControl(Customizer.withDefaults()))
                .addFilterBefore(autenticacao, AnonymousAuthenticationFilter.class)
                .addFilterAfter(emissaoCsrf, CsrfFilter.class)
                .exceptionHandling(c -> c.authenticationEntryPoint((req, res, e) -> res.setStatus(401)))
                .authorizeHttpRequests(a -> a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers("/admin/index.html", "/admin/login.html", "/admin/painel.js",
                                "/admin/login.js", "/admin/painel.css").permitAll()
                        .requestMatchers("/api/admin/auth/login", "/api/admin/auth/sessao").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .anyRequest().denyAll())
                .build();
    }

    private static SessaoAutenticada autenticarPorSessao(HttpServletRequest req, JdbcTemplate db) {
        String token = AutenticacaoAdmin.extrairCookie(req);
        if (token == null || !token.matches("adm_[0-9a-f]{64}")) return null;
        var sessoes = db.query("""
                SELECT c.identificador, s.contexto::text FROM sessoes_admin s
                JOIN contas_admin c ON c.id = s.admin_id
                WHERE s.digest = ? AND s.expira_em > clock_timestamp() AND c.ativo
                """, (rs, n) -> new SessaoAutenticada(rs.getString(1), rs.getString(2)), TokenOpaco.hash(token));
        return sessoes.isEmpty() ? null : sessoes.getFirst();
    }

    static OncePerRequestFilter filtroAutenticacao(JdbcTemplate db, TentativasAdmin tentativas,
                                                     boolean tokenLegadoHabilitado) {
        var rotasAdminProtegidas = PathPatternRequestMatcher.withDefaults().matcher("/api/admin/**");
        var rotasAuth = PathPatternRequestMatcher.withDefaults().matcher("/api/admin/auth/**");
        var rotaLogout = PathPatternRequestMatcher.withDefaults().matcher("/api/admin/auth/logout");
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                boolean proteger = rotasAdminProtegidas.matches(req) && !rotasAuth.matches(req);
                var reserva = proteger ? tentativas.reservar(req.getRemoteAddr()) : null;
                if (proteger && reserva == null) {
                    res.setStatus(429);
                    return;
                }
                SessaoAutenticada sessao = autenticarPorSessao(req, db);
                String identificador = null;
                if (sessao != null) {
                    String contexto = req.getHeader(AutenticacaoAdmin.CABECALHO_CONTEXTO);
                    boolean exigeContexto = rotaLogout.matches(req)
                            || (proteger && !"GET".equals(req.getMethod()) && !"HEAD".equals(req.getMethod()));
                    if ((contexto != null && !sessao.contexto().equals(contexto))
                            || (exigeContexto && contexto == null)) {
                        if (reserva != null) tentativas.autenticado(reserva);
                        res.setStatus(401);
                        return;
                    }
                    identificador = sessao.identificador();
                } else if (tokenLegadoHabilitado) {
                    identificador = autenticarPorTokenLegado(req, db);
                }
                if (identificador != null) {
                    var principal = new UsernamePasswordAuthenticationToken(identificador, null,
                            List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
                    SecurityContextHolder.getContext().setAuthentication(principal);
                    if (reserva != null) tentativas.autenticado(reserva);
                }
                chain.doFilter(req, res);
            }
        };
    }

    private static String autenticarPorTokenLegado(HttpServletRequest req, JdbcTemplate db) {
        String token = CabecalhoAutorizacao.extrair(req, "Bearer", "[0-9a-f]{64}");
        if (token == null) return null;
        var ids = db.queryForList("""
                SELECT admin_id FROM credenciais_admin
                WHERE digest = ? AND expira_em > CURRENT_TIMESTAMP AND NOT revogada
                """, String.class, TokenOpaco.hash(token));
        return ids.isEmpty() ? null : ids.getFirst();
    }
}
