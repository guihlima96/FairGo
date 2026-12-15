package br.fairgo.documentos;

import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.rendering.ImageType;
import org.apache.pdfbox.rendering.PDFRenderer;

/**
 * Renderização isolada de páginas PDF para visualização administrativa em JPEG,
 * executada em subprocesso com limites de memória, páginas e concorrência.
 */
public final class PdfVisualizacao extends ProcessoPdf {
    private static final int LIMITE = FormatoDocumento.LIMITE_BYTES;

    public static int contarPaginas(byte[] pdf) throws IOException {
        byte[] resposta = processar(pdf, PdfVisualizacao.class, "0");
        String texto = new String(resposta, StandardCharsets.US_ASCII);
        if (!texto.startsWith("PAGINAS:")) throw new IOException("Resposta inválida");
        int total = Integer.parseInt(texto.substring(8));
        if (total < 1 || total > 10) throw new IOException("Quantidade de páginas inválida");
        return total;
    }

    public static byte[] renderizarPagina(byte[] pdf, int pagina) throws IOException {
        if (pagina < 1 || pagina > 10) throw new IllegalArgumentException("Página inválida");
        byte[] imagem = processar(pdf, PdfVisualizacao.class, Integer.toString(pagina));
        if (imagem.length < 3 || imagem[0] != (byte) 0xFF || imagem[1] != (byte) 0xD8) {
            throw new IOException("Saída inválida");
        }
        return imagem;
    }

    public static void main(String[] args) throws IOException {
        if (args.length != 1) throw new IOException("Argumento inválido");
        int pagina = Integer.parseInt(args[0]);
        if (pagina < 0 || pagina > 10) throw new IOException("Página inválida");
        var saida = System.out;
        System.setOut(System.err);
        ImageIO.setUseCache(false);
        byte[] entrada = System.in.readNBytes(LIMITE + 1);
        if (entrada.length > LIMITE || !FormatoDocumento.ehPdf(entrada)) throw new IOException("PDF inválido");
        try (var doc = Loader.loadPDF(entrada)) {
            int paginas = doc.getNumberOfPages();
            if (doc.isEncrypted() || paginas < 1 || paginas > 10) throw new IOException("PDF inválido");
            if (pagina == 0) {
                saida.write(("PAGINAS:" + paginas).getBytes(StandardCharsets.US_ASCII));
                saida.flush();
                return;
            }
            if (pagina > paginas) throw new IOException("Página inexistente");
            var caixa = doc.getPage(pagina - 1).getCropBox();
            float lado = Math.max(caixa.getWidth(), caixa.getHeight());
            if (!Float.isFinite(lado) || lado <= 0 || lado > 14400) throw new IOException("Dimensão inválida");
            var renderer = new PDFRenderer(doc);
            renderer.setSubsamplingAllowed(true);
            BufferedImage imagem = renderer.renderImage(pagina - 1, Math.min(2f, 1800f / lado), ImageType.RGB);
            try {
                var bytes = new ByteArrayOutputStream();
                var writers = ImageIO.getImageWritersByFormatName("jpeg");
                if (!writers.hasNext()) throw new IOException("Codificador JPEG indisponível");
                var writer = writers.next();
                try (var out = ImageIO.createImageOutputStream(bytes)) {
                    writer.setOutput(out);
                    var param = writer.getDefaultWriteParam();
                    param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                    param.setCompressionQuality(0.88f);
                    writer.write(null, new IIOImage(imagem, null, null), param);
                } finally {
                    writer.dispose();
                }
                if (bytes.size() > LIMITE) System.exit(2);
                bytes.writeTo(saida);
                saida.flush();
            } finally {
                imagem.flush();
            }
        }
    }
}
