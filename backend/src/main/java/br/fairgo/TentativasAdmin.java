package br.fairgo;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;

/** Orçamento de tentativas na API administrativa por endereço efetivo da conexão. */
@Service
@EnableConfigurationProperties(PoliticaAdminTentativas.class)
class TentativasAdmin {
    private final ControleTentativas controle;
    private final PoliticaAdminTentativas politica;

    TentativasAdmin(ControleTentativas controle, PoliticaAdminTentativas politica) {
        this.controle = controle;
        this.politica = politica;
    }

    /** Reserva uma tentativa antes de consultar credenciais; retorna null com o orçamento esgotado. */
    ControleTentativas.Reserva reservar(String origem) {
        controle.limparExpirados();
        return controle.reservar("admin-origem:" + origem, politica.maximo(), politica.segundos());
    }

    /** Autenticação válida: devolve a reserva à janela original. */
    void autenticado(ControleTentativas.Reserva reserva) {
        controle.devolver(reserva);
    }
}
