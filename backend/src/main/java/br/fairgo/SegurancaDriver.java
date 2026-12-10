package br.fairgo;

import java.io.IOException;
import br.fairgo.seguranca.DerivacaoLimitada;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;
import java.util.*;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.context.annotation.*;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class SegurancaDriver {
    @Bean
    PasswordEncoder senhasDriver(@Value("${fairgo.pbkdf2.concorrencia:2}") int limite) {
        return new DerivacaoLimitada(new Pbkdf2PasswordEncoder("", 16, 600000,
                Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256), limite);
    }

    OncePerRequestFilter filtroBearer(JdbcTemplate db) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                var auths = Collections.list(req.getHeaders("Authorization"));
                if (auths.size() == 1 && auths.getFirst().matches("Bearer drv_[0-9a-f]{64}")) {
                    String digest = TokenOpaco.hash(auths.getFirst().substring(7));
                    var ids = db.queryForList("""
                            SELECT usuario_id FROM sessoes_driver
                            WHERE digest=? AND expira_em > clock_timestamp()
                            UNION ALL
                            SELECT s.usuario_id FROM renovacoes_driver r JOIN sessoes_driver s ON s.digest=r.sessao
                            WHERE r.acesso=? AND r.atual AND r.acesso_ate > clock_timestamp() AND r.renovacao_ate > clock_timestamp()
                            """, UUID.class, digest, digest);
                    if (!ids.isEmpty()) {
                        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                                ids.get(0), null, List.of(new SimpleGrantedAuthority("ROLE_DRIVER"))));
                    }
                }
                chain.doFilter(req, res);
            }
        };
    }

    @Bean
    @Order(1)
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    SecurityFilterChain driver(HttpSecurity http, JdbcTemplate db) throws Exception {
        var bearer = filtroBearer(db);
        return http.securityMatcher("/api/driver/**")
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.disable()).requestCache(c -> c.disable())
                .addFilterBefore(bearer, AnonymousAuthenticationFilter.class)
                .exceptionHandling(c -> c.authenticationEntryPoint((req,res,e) -> res.setStatus(401)))
                .authorizeHttpRequests(a -> a.requestMatchers(HttpMethod.POST, "/api/driver/contas",
                        "/api/driver/sessoes", "/api/driver/sessoes/renovacao", "/api/driver/recuperacao", "/api/driver/recuperacao/confirmacao").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/driver/veiculos", "/api/driver/veiculos/crlv/analise",
                                "/api/driver/me/verificacoes/*/solicitacoes",
                                "/api/driver/me/verificacoes/*/confirmacao").hasRole("DRIVER")
                        .requestMatchers(HttpMethod.PUT, "/api/driver/me/documentos/*", "/api/driver/veiculos/*/dados",
                                "/api/driver/veiculos/*/crlv").hasRole("DRIVER")
                        .requestMatchers(HttpMethod.GET, "/api/driver/me/situacao", "/api/driver/me", "/api/driver/veiculos", "/api/driver/veiculos/*").hasRole("DRIVER")
                        .requestMatchers(HttpMethod.DELETE, "/api/driver/sessoes/atual").hasRole("DRIVER")
                        .anyRequest().denyAll()).build();
    }
}
