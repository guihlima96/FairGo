package br.fairgo.veiculos;

import br.fairgo.documentos.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.*;
import java.time.Year;
import java.util.*;
import java.text.Normalizer;
import static br.fairgo.documentos.TextoPdf.Trecho;

/** Protótipo interno. Apenas o resultado permitido atravessa o pipe de saída. */
public final class CrlvDigital extends ProcessoPdf {
    public enum Documento { CRLV, SEM_TEXTO, NAO_RECONHECIDO, ILEGIVEL }
    public enum Estado { IDENTIFICADO, AUSENTE, INVALIDO, AMBIGUO }
    public enum Campo {
        PLACA("PLACA","[A-Z]{3}[0-9][A-Z0-9][0-9]{2}"),
        RENAVAM("CODIGO RENAVAM","[0-9]{11}"),
        MODELO("MARCA / MODELO / VERSAO",".{1,80}"),
        FABRICACAO("ANO FABRICACAO","[12][0-9]{3}"),
        ANO_MODELO("ANO MODELO","[12][0-9]{3}"),
        COR("COR PREDOMINANTE","[\\p{L} -]{2,40}"),
        CHASSI("CHASSI","[A-HJ-NPR-Z0-9]{17}"),
        COMBUSTIVEL("COMBUSTIVEL","[\\p{L} /-]{2,45}"),
        CATEGORIA("CATEGORIA","[\\p{L} -]{2,40}"),
        LOTACAO("LOTACAO","[0-9]{1,3}"),
        EXERCICIO("EXERCICIO","[12][0-9]{3}"),
        LOCAL("LOCAL",".{2,60}"), UF("UF","AC|AL|AP|AM|BA|CE|DF|ES|GO|MA|MT|MS|MG|PA|PB|PR|PE|PI|RJ|RN|RS|RO|RR|SC|SP|SE|TO");
        final String rotulo, formato;
        Campo(String rotulo, String formato) { this.rotulo = rotulo; this.formato = formato; }
    }
    public record Valor(Estado estado, String texto, Integer numero) {}
    public record Resultado(Documento documento, Map<Campo,Valor> campos) {}
    private static final ObjectMapper JSON = new ObjectMapper();

    public static Resultado extrair(byte[] pdf) throws IOException {
        return extrair(pdf,CrlvDigital.class);
    }

    public static Resultado extrairCadastro(byte[] pdf) throws IOException {
        return extrair(pdf,Cadastro.class);
    }

    private static Resultado extrair(byte[] pdf, Class<?> trabalhador) throws IOException {
        if (pdf.length > FormatoDocumento.LIMITE_BYTES) throw new IOException("Entrada excedida");
        if (!FormatoDocumento.ehPdf(pdf)) return new Resultado(Documento.NAO_RECONHECIDO, Map.of());
        return JSON.readValue(processar(pdf, trabalhador), Resultado.class);
    }

    private static String chave(String texto) {
        return Normalizer.normalize(texto, Normalizer.Form.NFD).replaceAll("\\p{M}", "")
            .toUpperCase(Locale.ROOT).strip();
    }

    static Resultado interpretar(List<Trecho> blocos) {
        return interpretar(blocos,EnumSet.allOf(Campo.class));
    }

    private static Resultado interpretar(List<Trecho> blocos, Set<Campo> permitidos) {
        if (blocos.isEmpty()) return new Resultado(Documento.SEM_TEXTO, Map.of());
        if (blocos.stream().map(b -> chave(b.texto())).noneMatch(t -> t.equals("CRLV-E") ||
            t.matches("CERTIFICADO DE REGISTRO E LICENCIAMENTO DE VEICULO( - DIGITAL)?")))
            return new Resultado(Documento.NAO_RECONHECIDO, Map.of());
        var campos = new EnumMap<Campo,Valor>(Campo.class);
        for (Campo campo : permitidos) {
            var valores = new ArrayList<String>();
            for (var b : blocos) {
                String[] par = b.texto().split(":", 2);
                if (!chave(par[0]).equals(campo.rotulo)) continue;
                if (par.length == 2) valores.add(par[1].strip());
                else for (var candidato : blocos) {
                    float dy = candidato.y() - b.y();
                    if (candidato.pagina() == b.pagina() && Math.abs(candidato.x()-b.x()) <= 2 &&
                        dy >= 6 && dy <= 17 && !candidato.texto().contains(":") &&
                        Arrays.stream(Campo.values()).noneMatch(c -> c.rotulo.equals(chave(candidato.texto()))) &&
                        !chave(candidato.texto()).matches("NOME|CPF/CNPJ|PROPRIETARIO"))
                        valores.add(candidato.texto());
                }
            }
            Valor valor = new Valor(Estado.AUSENTE,null,null);
            if (valores.size() > 1) valor = new Valor(Estado.AMBIGUO,null,null);
            if (valores.size() == 1) {
                String v = valores.get(0).toUpperCase(Locale.ROOT);
                if (campo == Campo.PLACA) v = v.replaceFirst("^([A-Z]{3})-", "$1");
                if (!v.matches(campo.formato)) valor = new Valor(Estado.INVALIDO,null,null);
                else valor = switch (campo) {
                    case FABRICACAO, ANO_MODELO, EXERCICIO, LOTACAO -> new Valor(Estado.IDENTIFICADO,null,Integer.valueOf(v));
                    default -> new Valor(Estado.IDENTIFICADO,v,null);
                };
            }
            campos.put(campo,valor);
        }
        return new Resultado(Documento.CRLV,campos);
    }

    public static void main(String[] args) throws IOException {
        executar(EnumSet.allOf(Campo.class));
    }

    public static final class Cadastro {
        public static void main(String[] args) throws IOException {
            executar(EnumSet.of(Campo.PLACA,Campo.FABRICACAO));
        }
    }

    private static void executar(Set<Campo> permitidos) throws IOException {
        var saida = System.out;
        System.setOut(System.err);
        Resultado resultado;
        try {
            resultado = interpretar(TextoPdf.lerNoProcessoFilho(System.in.readNBytes(FormatoDocumento.LIMITE_BYTES+1)),permitidos);
        } catch (IOException | RuntimeException e) {
            resultado = new Resultado(Documento.ILEGIVEL,Map.of());
        }
        JSON.writeValue(saida,resultado);
    }
}
