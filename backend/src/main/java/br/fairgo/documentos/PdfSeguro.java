package br.fairgo.documentos;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.rendering.*;

public final class PdfSeguro extends ProcessoPdf {
    private static final int LIMITE = FormatoDocumento.LIMITE_BYTES;
    public static final class Ocupado extends IOException {}
    public static final class SaidaExcedida extends IOException {}
    public static byte[] converter(byte[] dados) throws IOException {
        byte[] copia = processar(dados, PdfSeguro.class);
        if (!FormatoDocumento.ehPdf(copia)) throw new IOException("Saída inválida");
        return copia;
    }

    public static void main(String[] args) throws IOException {
        var saida = System.out;
        System.setOut(System.err);
        javax.imageio.ImageIO.setUseCache(false);
        byte[] entrada = System.in.readNBytes(LIMITE + 1);
        if (entrada.length > LIMITE) throw new IOException();
        try (var original = Loader.loadPDF(entrada); var limpo = new PDDocument()) {
            int paginas = original.getNumberOfPages();
            if (original.isEncrypted() || paginas < 1 || paginas > 10) throw new IOException();
            var renderer = new PDFRenderer(original);
            renderer.setSubsamplingAllowed(true);
            for (int i = 0; i < paginas; i++) {
                var caixa = original.getPage(i).getCropBox();
                float lado = Math.max(caixa.getWidth(), caixa.getHeight());
                if (!Float.isFinite(lado) || lado <= 0 || lado > 14400) throw new IOException();
                var imagem = renderer.renderImage(i, Math.min(2f, 1800f / lado), ImageType.RGB);
                var pagina = new PDPage(new PDRectangle(imagem.getWidth(), imagem.getHeight()));
                limpo.addPage(pagina);
                try (var conteudo = new PDPageContentStream(limpo, pagina)) {
                    conteudo.drawImage(JPEGFactory.createFromImage(limpo, imagem, 0.86f), 0, 0);
                } finally {
                    imagem.flush();
                }
            }
            var bytes = new ByteArrayOutputStream();
            limpo.save(bytes);
            if (bytes.size() > LIMITE) System.exit(2);
            bytes.writeTo(saida);
            saida.flush();
        }
    }
}
