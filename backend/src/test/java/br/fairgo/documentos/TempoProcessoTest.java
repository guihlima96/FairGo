package br.fairgo.documentos;

import java.net.SocketTimeoutException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TempoProcessoTest extends ProcessoPdf {
    public static void main(String[] args) throws Exception { Thread.sleep(60000); }

    @Test void trabalhadorTravadoEEncerrado() {
        assertThrows(SocketTimeoutException.class, () -> processar(new byte[]{1}, TempoProcessoTest.class));
    }
}
