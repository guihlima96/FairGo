package br.fairgo;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

/** Cotas de tentativas do login administrativo por origem, par, conta e orçamento global. */
@Service
@EnableConfigurationProperties(PoliticaLoginAdmin.class)
class TentativasLoginAdmin {
    record Reserva(ControleTentativas.Reserva par, ControleTentativas.Reserva conta) {}

    private final ControleTentativas controle;
    private final PoliticaLoginAdmin politica;

    TentativasLoginAdmin(ControleTentativas controle, PoliticaLoginAdmin politica) {
        this.controle = controle;
        this.politica = politica;
    }

    void limitarOrigem(String origem) {
        controle.limparExpirados();
        exigir("admin-login-ip:" + origem, politica.origem());
    }

    @Transactional
    public Reserva reservar(String origem, String identificador) {
        String par = origem + ":" + identificador;
        var porPar = exigir("admin-login-par:" + par, politica.par());
        var porConta = exigir("admin-login-conta:" + identificador, politica.conta());
        exigir("admin-login-global", politica.global());
        return new Reserva(porPar, porConta);
    }

    void sucesso(Reserva reserva) {
        controle.devolver(reserva.par());
        controle.devolver(reserva.conta());
    }

    private ControleTentativas.Reserva exigir(String chave, PoliticaLoginAdmin.Cota cota) {
        var r = controle.reservar(chave, cota.maximo(), cota.segundos());
        if (r == null) throw new ResponseStatusException(TOO_MANY_REQUESTS);
        return r;
    }
}
