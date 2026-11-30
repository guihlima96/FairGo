package br.fairgo;

import java.time.Year;

record ElegibilidadeVeicular(int portas, boolean arCondicionado, int anoFabricacao) {
    boolean elegivel(Year referencia, Integer limiteMunicipal) {
        long idade = (long) referencia.getValue() - anoFabricacao;
        return limiteMunicipal != null && portas >= 4 && arCondicionado
                && idade >= 0 && idade <= Math.min(11, limiteMunicipal);
    }
}
