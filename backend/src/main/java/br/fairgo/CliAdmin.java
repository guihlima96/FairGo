package br.fairgo;

import java.io.Console;
import java.util.Arrays;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

/**
 * Execução local pontual para criação e manutenção de administradores sem expor cadastro público.
 * Ativada apenas quando {@code fairgo.admin.cli} é informado (ex.: {@code --fairgo.admin.cli=criar}).
 */
@Component
@ConditionalOnProperty("fairgo.admin.cli")
class CliAdmin implements ApplicationRunner {
    private final ContaAdminProvisionamento provisionamento;
    private final ConfigurableApplicationContext contexto;

    CliAdmin(ContaAdminProvisionamento provisionamento, ConfigurableApplicationContext contexto) {
        this.provisionamento = provisionamento;
        this.contexto = contexto;
    }

    @Override
    public void run(ApplicationArguments args) {
        String acao = valor(args, "fairgo.admin.cli");
        int codigo = 0;
        try {
            switch (acao) {
                case "criar" -> {
                    String identificador = exigir(args, "admin.identificador");
                    String nome = exigir(args, "admin.nome");
                    String email = exigir(args, "admin.email");
                    String senha = lerSenha("Senha do administrador: ");
                    var id = provisionamento.criar(identificador, nome, email, senha);
                    System.out.println("Administrador criado: " + id);
                }
                case "redefinir-senha" -> {
                    String email = exigir(args, "admin.email");
                    String senha = lerSenha("Nova senha do administrador: ");
                    provisionamento.redefinirSenha(email, senha);
                    System.out.println("Senha redefinida e sessões anteriores revogadas.");
                }
                case "desativar" -> {
                    provisionamento.definirAtivo(exigir(args, "admin.email"), false);
                    System.out.println("Conta administrativa desativada e sessões revogadas.");
                }
                case "ativar" -> {
                    provisionamento.definirAtivo(exigir(args, "admin.email"), true);
                    System.out.println("Conta administrativa ativada.");
                }
                default -> throw new IllegalArgumentException("Ação administrativa desconhecida: " + acao);
            }
        } catch (RuntimeException ex) {
            System.err.println(ex.getMessage());
            codigo = 1;
        }
        int saida = codigo;
        System.exit(SpringApplication.exit(contexto, () -> saida));
    }

    private static String valor(ApplicationArguments args, String chave) {
        var valores = args.getOptionValues(chave);
        return valores == null || valores.isEmpty() ? "" : valores.getFirst();
    }

    private static String exigir(ApplicationArguments args, String chave) {
        String v = valor(args, chave);
        if (v.isBlank()) throw new IllegalArgumentException("Parâmetro obrigatório ausente: --" + chave);
        return v;
    }

    private static String lerSenha(String prompt) {
        String env = System.getenv("FAIRGO_ADMIN_SENHA");
        if (env != null && !env.isEmpty()) return env;
        Console console = System.console();
        if (console != null) {
            char[] digitada = console.readPassword(prompt);
            if (digitada != null) {
                try {
                    return new String(digitada);
                } finally {
                    Arrays.fill(digitada, '\0');
                }
            }
        }
        throw new IllegalArgumentException("Informe a senha no console interativo ou via FAIRGO_ADMIN_SENHA.");
    }
}
