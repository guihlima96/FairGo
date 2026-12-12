package br.fairgo;

import java.util.Collections;
import jakarta.servlet.http.HttpServletRequest;

/**
 * Leitura defensiva de cabeçalho Authorization único para esquemas Bearer/Refresh.
 */
final class CabecalhoAutorizacao {
    private CabecalhoAutorizacao() {}

    static String extrair(HttpServletRequest req, String esquema, String padraoToken) {
        var auths = Collections.list(req.getHeaders("Authorization"));
        if (auths.size() != 1) return null;
        String prefixo = esquema + " ";
        String valor = auths.getFirst();
        if (!valor.startsWith(prefixo)) return null;
        String token = valor.substring(prefixo.length());
        return token.matches(padraoToken) ? token : null;
    }
}
