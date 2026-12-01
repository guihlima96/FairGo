package br.fairgo;

import java.util.UUID;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.TOO_MANY_REQUESTS;

/**
 * Cota compartilhada dos uploads manuais de um titular Driver. A reserva é um único comando atômico
 * fora de qualquer transação do chamador: sobrevive a falhas posteriores e não é devolvida.
 */
@Service
@EnableConfigurationProperties(PoliticaUploadManual.class)
class TentativasUpload {
    private final ControleTentativas controle;
    private final PoliticaUploadManual politica;

    TentativasUpload(ControleTentativas controle, PoliticaUploadManual politica) {
        this.controle = controle;
        this.politica = politica;
    }

    void reservar(UUID titular) {
        controle.limparExpirados();
        if (controle.reservar("upload-manual:" + titular, politica.maximo(), politica.segundos()) == null)
            throw new ResponseStatusException(TOO_MANY_REQUESTS);
    }
}
