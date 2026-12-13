package br.fairgo.seguranca;

import java.util.UUID;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;

/**
 * Verifica credenciais contra um hash armazenado ou contra um hash fictício
 * para manter tempo de resposta equivalente quando a conta não existe ou está inativa.
 */
@Component
public class VerificadorCredencial {
    private final PasswordEncoder senhas;
    private final String hashFicticio;

    public VerificadorCredencial(PasswordEncoder senhas) {
        this.senhas = senhas;
        this.hashFicticio = senhas.encode(UUID.randomUUID().toString());
    }

    public boolean conferir(CharSequence senhaInformada, String hashArmazenado) {
        boolean possuiHash = hashArmazenado != null;
        return senhas.matches(senhaInformada, possuiHash ? hashArmazenado : hashFicticio) && possuiHash;
    }
}
