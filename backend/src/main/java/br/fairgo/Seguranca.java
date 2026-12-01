package br.fairgo;

import java.io.IOException;
import java.util.List;
import jakarta.servlet.*;
import jakarta.servlet.http.*;
import org.springframework.context.annotation.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

@Configuration
class Seguranca {
    @Bean
    SecurityFilterChain api(HttpSecurity http, JdbcTemplate db, TentativasAdmin tentativas) throws Exception {
        var rotasAdmin = PathPatternRequestMatcher.withDefaults().matcher("/api/admin/**");
        var bearer = new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
                    throws ServletException, IOException {
                // Apenas rotas administrativas protegidas; origem = par da conexão (sem cabeçalhos encaminhados).
                var reserva = rotasAdmin.matches(req) ? tentativas.reservar(req.getRemoteAddr()) : null;
                if (rotasAdmin.matches(req) && reserva == null) {
                    res.setStatus(429);
                    return;
                }
                String auth = req.getHeader("Authorization");
                if (auth != null && auth.matches("Bearer [0-9a-f]{64}")) {
                    var ids = db.queryForList("""
                            SELECT admin_id FROM credenciais_admin
                            WHERE digest = ? AND expira_em > CURRENT_TIMESTAMP AND NOT revogada
                            """, String.class, TokenOpaco.hash(auth.substring(7)));
                    if (!ids.isEmpty()) {
                        var principal = new UsernamePasswordAuthenticationToken(ids.get(0), null,
                                List.of(new SimpleGrantedAuthority("ROLE_ADMIN")));
                        SecurityContextHolder.getContext().setAuthentication(principal);
                        if (reserva != null) tentativas.autenticado(reserva);
                    }
                }
                chain.doFilter(req, res);
            }
        };
        return http.sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .csrf(c -> c.disable())
                .requestCache(c -> c.disable())
                .addFilterBefore(bearer, AnonymousAuthenticationFilter.class)
                .exceptionHandling(c -> c.authenticationEntryPoint((req,res,e) -> res.setStatus(401)))
                .authorizeHttpRequests(a -> a.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll().requestMatchers("/admin/index.html", "/admin/painel.js", "/admin/painel.css").permitAll()
                        .requestMatchers("/api/admin/**").hasRole("ADMIN")
                        .anyRequest().denyAll()).build();
    }

}
