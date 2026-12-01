package br.fairgo;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

@Service
@EnableConfigurationProperties(PoliticaContato.class)
class TentativasContato {
    private final ControleTentativas controle;
    private final TransactionTemplate tx;
    private final PoliticaContato politica;

    TentativasContato(ControleTentativas controle, TransactionTemplate tx, PoliticaContato politica) {
        this.controle = controle;
        this.tx = tx;
        this.politica = politica;
    }

    void emitir(String origem) { reservar("contato-emissao", origem, politica.emissao()); }
    void confirmar(String origem) { reservar("contato-confirmacao", origem, politica.confirmacao()); }

    private void reservar(String operacao, String origem, PoliticaContato.Janela janela) {
        controle.limparExpirados();
        tx.executeWithoutResult(status -> {
            if (controle.reservar(operacao + ":origem:" + origem, janela.origem(), janela.segundos()) == null
                    || controle.reservar(operacao + ":global", janela.global(), janela.segundos()) == null)
                throw new ResponseStatusException(TOO_MANY_REQUESTS);
        });
    }
}
