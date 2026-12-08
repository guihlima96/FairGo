package br.fairgo;

import java.util.Collections;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.UNAUTHORIZED;

@RestController
class RenovacaoSessaoDriver {
    private final SessoesDriver sessoes;
    private final TentativasDriver tentativas;

    RenovacaoSessaoDriver(SessoesDriver sessoes, TentativasDriver tentativas) {
        this.sessoes = sessoes;
        this.tentativas = tentativas;
    }

    @PostMapping("/api/driver/sessoes/renovacao")
    SessoesDriver.Credenciais renovar(HttpServletRequest req) {
        tentativas.limitarOrigem("renovacao-ip:" + req.getRemoteAddr(), 120);
        tentativas.limitarOrigem("renovacao-global", 6000);
        var auths = Collections.list(req.getHeaders("Authorization"));
        if (auths.size() != 1 || !auths.getFirst().matches("Refresh rfr_[0-9a-f]{64}"))
            throw new ResponseStatusException(UNAUTHORIZED);
        return sessoes.renovar(auths.getFirst().substring(8));
    }
}
