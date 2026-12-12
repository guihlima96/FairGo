package br.fairgo;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE;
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
        if (!sessoes.rotativaHabilitada()) throw new ResponseStatusException(SERVICE_UNAVAILABLE);
        tentativas.limitarRenovacaoOrigem(req.getRemoteAddr());
        String token = CabecalhoAutorizacao.extrair(req, "Refresh", "rfr_[0-9a-f]{64}");
        if (token == null) throw new ResponseStatusException(UNAUTHORIZED);
        tentativas.limitarRenovacaoGlobal();
        return sessoes.renovar(token);
    }
}
