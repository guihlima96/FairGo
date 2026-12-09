package br.fairgo;

import br.fairgo.veiculos.CrlvDigital.*;
import jakarta.servlet.http.HttpServletResponse;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.security.Principal;
import java.time.LocalDate;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.junit.jupiter.api.Assertions.*;

class AnaliseCrlvDriverTest {
    private static final byte[] PDF = "%PDF-1.4\n%%EOF\n".getBytes(StandardCharsets.US_ASCII);

    static Map<String, String> cabecalhos(AnaliseCrlvDriver servico) {
        var mapa = new HashMap<String, String>();
        var res = (HttpServletResponse) Proxy.newProxyInstance(
                HttpServletResponse.class.getClassLoader(),
                new Class<?>[]{HttpServletResponse.class},
                (proxy, method, args) -> {
                    if ("setHeader".equals(method.getName()) && args != null && args.length == 2) {
                        mapa.put((String) args[0], (String) args[1]);
                    }
                    return null;
                });
        servico.cabecalhoAnalise(res);
        return mapa;
    }

    static TentativasDriver semLimites() {
        return new TentativasDriver(null, null, null, null) {
            @Override void limitarOrigem(String chave, int maximo) {}
        };
    }

    static MultipartFile arquivoPdf() {
        return new MultipartFile() {
            @Override public String getName() { return "arquivo"; }
            @Override public String getOriginalFilename() { return "crlv.pdf"; }
            @Override public String getContentType() { return "application/pdf"; }
            @Override public boolean isEmpty() { return false; }
            @Override public long getSize() { return PDF.length; }
            @Override public byte[] getBytes() { return PDF.clone(); }
            @Override public InputStream getInputStream() { return new ByteArrayInputStream(PDF); }
            @Override public void transferTo(File dest) throws IOException { throw new UnsupportedOperationException(); }
        };
    }

    @Test void desativadoPorPadraoEExigeLoopbackQuandoAtivo() {
        var extracoes = new AtomicInteger();
        var servico = new AnaliseCrlvDriver(false, "0.0.0.0", semLimites(), null, null) {
            @Override Resultado extrair(byte[] bytes) {
                extracoes.incrementAndGet();
                return new Resultado(Documento.CRLV, Map.of());
            }
        };
        assertFalse(servico.ativo());
        assertEquals("false", cabecalhos(servico).get(AnaliseCrlvDriver.CABECALHO_DISPONIVEL));

        UUID titular = UUID.randomUUID();
        Principal sessao = titular::toString;
        var erroAnalise = assertThrows(ResponseStatusException.class,
                () -> servico.analisar(arquivoPdf(), sessao));
        assertEquals(HttpStatus.NOT_FOUND, erroAnalise.getStatusCode());

        var erroConfirmacao = assertThrows(ResponseStatusException.class,
                () -> servico.confirmar(UUID.randomUUID(), arquivoPdf(), "prova", "ausente", sessao));
        assertEquals(HttpStatus.NOT_FOUND, erroConfirmacao.getStatusCode());
        assertEquals(0, extracoes.get());

        assertThrows(IllegalArgumentException.class,
                () -> new AnaliseCrlvDriver(true, "0.0.0.0", semLimites(), null, null));
    }

    @Test void confereTitularidadeEProvaAntesDaReextracao() throws IOException {
        UUID titular = UUID.randomUUID();
        UUID outro = UUID.randomUUID();
        UUID veiculoTitular = UUID.randomUUID();
        var extracoes = new AtomicInteger();
        var bloqueios = new AtomicInteger();

        var cadastros = new CadastroCompartilhado(null, null, null) {
            @Override String estado(Alvo alvo, UUID id, boolean bloquear, UUID motorista) {
                if (!veiculoTitular.equals(id) || !titular.equals(motorista)) {
                    throw new ResponseStatusException(HttpStatus.NOT_FOUND);
                }
                if (bloquear) bloqueios.incrementAndGet();
                return "PENDENTE";
            }

            @Override Documento enviarConferido(Alvo alvo, UUID id, Tipo tipo, MultipartFile arquivo, Boolean ear,
                    LocalDate validade, Principal responsavel, UUID motorista, Runnable conferir) {
                estado(alvo, id, true, motorista);
                conferir.run();
                return new Documento(UUID.randomUUID(), tipo, validade, ear);
            }
        };

        var servico = new AnaliseCrlvDriver(true, "127.0.0.1", semLimites(), cadastros, null) {
            @Override Resultado extrair(byte[] bytes) {
                extracoes.incrementAndGet();
                return new Resultado(Documento.CRLV, Map.of(
                        Campo.PLACA, new Valor(Estado.IDENTIFICADO, "ABC1D23", null),
                        Campo.FABRICACAO, new Valor(Estado.IDENTIFICADO, null, 2020)));
            }
        };
        assertEquals("true", cabecalhos(servico).get(AnaliseCrlvDriver.CABECALHO_DISPONIVEL));

        var previaTitular = servico.analisar(arquivoPdf(), titular::toString);
        var previaOutro = servico.analisar(arquivoPdf(), outro::toString);
        assertNotEquals(previaTitular.prova(), previaOutro.prova());
        assertEquals(2, extracoes.get());

        // Terceiro tentando confirmar veículo alheio (mesmo com prova do titular ou própria): 404 antes da reextração.
        for (String prova : List.of(previaTitular.prova(), previaOutro.prova())) {
            var terceiro = assertThrows(ResponseStatusException.class,
                    () -> servico.confirmar(veiculoTitular, arquivoPdf(), prova, "ausente", outro::toString));
            assertEquals(HttpStatus.NOT_FOUND, terceiro.getStatusCode());
        }
        assertEquals(2, extracoes.get());
        assertEquals(0, bloqueios.get());

        // Titular tentando reutilizar prova HMAC emitida para outro titular: 409 antes da reextração.
        var provaAlheia = assertThrows(ResponseStatusException.class,
                () -> servico.confirmar(veiculoTitular, arquivoPdf(), previaOutro.prova(), "ausente", titular::toString));
        assertEquals(HttpStatus.CONFLICT, provaAlheia.getStatusCode());
        assertEquals(2, extracoes.get());
        assertEquals(0, bloqueios.get());
    }
}
