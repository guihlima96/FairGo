package br.fairgo.seguranca;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.crypto.password.Pbkdf2PasswordEncoder;

/**
 * Configuração compartilhada de derivação de senhas do backend.
 * Mantém o mesmo algoritmo PBKDF2-HMAC-SHA256 e limite de concorrência entre contextos.
 */
@Configuration
public class ConfiguracaoSenhas {

    @Bean
    public PasswordEncoder passwordEncoder(@Value("${fairgo.pbkdf2.concorrencia:2}") int limite) {
        return new DerivacaoLimitada(
                new Pbkdf2PasswordEncoder("", 16, 600000,
                        Pbkdf2PasswordEncoder.SecretKeyFactoryAlgorithm.PBKDF2WithHmacSHA256),
                limite);
    }
}
