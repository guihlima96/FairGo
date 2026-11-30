package br.fairgo.documentos;

import java.io.*;
import java.util.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.text.*;

/** Uso exclusivo no trabalhador PDF. Coordenadas ajustadas à direção do texto. */
public final class TextoPdf extends PDFTextStripper {
    public record Trecho(int pagina, float x, float y, String texto) {}
    private final List<Trecho> trechos = new ArrayList<>();

    private float fimX;

    private TextoPdf() { setSortByPosition(true); }

    public static List<Trecho> lerNoProcessoFilho(byte[] entrada) throws IOException {
        FormatoDocumento.conferirEntrada(entrada);
        try (var pdf = Loader.loadPDF(entrada)) {
            if (pdf.isEncrypted() || pdf.getNumberOfPages() < 1 || pdf.getNumberOfPages() > 10)
                throw new IOException();
            for (var pagina : pdf.getPages()) {
                var caixa = pagina.getCropBox();
                for (float lado : new float[]{caixa.getWidth(), caixa.getHeight()})
                    if (!Float.isFinite(lado) || lado <= 0 || lado > 14400) throw new IOException();
            }
            var leitor = new TextoPdf();
            leitor.writeText(pdf, Writer.nullWriter());
            return leitor.trechos;
        }
    }

    @Override protected void writeString(String texto, List<TextPosition> posicoes) throws IOException {
        if (trechos.size() >= 4096 || texto.length() > 2048) throw new IOException();
        if (!texto.isBlank() && !posicoes.isEmpty()) {
            var p = posicoes.get(0);
            var atual = new Trecho(getCurrentPageNo(), p.getXDirAdj(), p.getYDirAdj(), texto.strip());
            if (!trechos.isEmpty()) {
                var anterior = trechos.get(trechos.size()-1);
                float intervalo = atual.x() - fimX;
                if (anterior.pagina() == atual.pagina() && Math.abs(anterior.y()-atual.y()) < 1 &&
                        intervalo >= -0.5f && intervalo <= Math.max(4, 2*p.getWidthOfSpace())) {
                    String linha = anterior.texto() + " " + atual.texto();
                    if (linha.length() > 2048) throw new IOException();
                    atual = new Trecho(atual.pagina(), anterior.x(), anterior.y(), linha);
                    trechos.remove(trechos.size()-1);
                }
            }
            var ultima = posicoes.get(posicoes.size()-1);
            fimX = ultima.getXDirAdj() + ultima.getWidthDirAdj();
            trechos.add(atual);
        }
    }
}
