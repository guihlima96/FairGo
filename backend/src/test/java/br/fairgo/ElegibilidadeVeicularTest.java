package br.fairgo;

import java.time.Year;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ElegibilidadeVeicularTest {
    private final Year ano = Year.of(2026);

    @Test
    void limitesInclusivosETransicaoDeAno() {
        var veiculo = new ElegibilidadeVeicular(4, true, 2015);
        assertTrue(veiculo.elegivel(ano, 11));
        assertFalse(veiculo.elegivel(ano.plusYears(1), 11));
        assertFalse(veiculo.elegivel(ano.plusYears(1), 15));
        assertFalse(veiculo.elegivel(ano, 10));
        assertTrue(new ElegibilidadeVeicular(5, true, 2016).elegivel(ano, 10));
        assertTrue(new ElegibilidadeVeicular(4, true, 2026).elegivel(ano, 0));
        assertFalse(new ElegibilidadeVeicular(4, true, 2027).elegivel(ano, 11));
    }

    @Test
    void exigeParametroPortasEArCondicionado() {
        assertFalse(new ElegibilidadeVeicular(4, true, 2026).elegivel(ano, null));
        assertFalse(new ElegibilidadeVeicular(3, true, 2026).elegivel(ano, 11));
        assertFalse(new ElegibilidadeVeicular(4, false, 2026).elegivel(ano, 11));
    }
}
