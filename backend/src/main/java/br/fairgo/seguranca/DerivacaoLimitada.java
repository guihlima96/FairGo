package br.fairgo.seguranca;

import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.springframework.security.crypto.password.PasswordEncoder;

public final class DerivacaoLimitada implements PasswordEncoder {
    public static final class Saturada extends RuntimeException {}
    private final PasswordEncoder encoder;
    private final Semaphore vagas;

    public DerivacaoLimitada(PasswordEncoder encoder, int limite) {
        if (limite < 1) throw new IllegalArgumentException("Concorrência PBKDF2 deve ser positiva");
        this.encoder = encoder;
        this.vagas = new Semaphore(limite);
    }

    private <T> T executar(Supplier<T> operacao) {
        if (!vagas.tryAcquire()) throw new Saturada();
        try {
            return operacao.get();
        } finally {
            vagas.release();
        }
    }

    @Override public String encode(CharSequence senha) {
        return executar(() -> encoder.encode(senha));
    }

    @Override public boolean matches(CharSequence senha, String hash) {
        return executar(() -> encoder.matches(senha, hash));
    }

    @Override public boolean upgradeEncoding(String hash) {
        return encoder.upgradeEncoding(hash);
    }
}
