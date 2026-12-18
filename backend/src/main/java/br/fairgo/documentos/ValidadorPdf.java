package br.fairgo.documentos;

import java.io.IOException;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;

/**
 * Validação estrutural compartilhada de documentos PDF dentro do processo trabalhador.
 */
final class ValidadorPdf {
    static final int MAX_PAGINAS = 10;
    static final float MAX_DIMENSAO_PONTOS = 14400f;

    private ValidadorPdf() {}

    static PDDocument carregarValidado(byte[] entrada) throws IOException {
        FormatoDocumento.conferirEntrada(entrada);
        PDDocument pdf = Loader.loadPDF(entrada);
        try {
            int paginas = pdf.getNumberOfPages();
            if (pdf.isEncrypted() || paginas < 1 || paginas > MAX_PAGINAS) {
                throw new IOException("PDF inválido");
            }
            for (var pagina : pdf.getPages()) {
                var caixa = pagina.getCropBox();
                if (caixa == null) throw new IOException("Página sem dimensões");
                for (float lado : new float[]{caixa.getWidth(), caixa.getHeight()}) {
                    if (!Float.isFinite(lado) || lado <= 0 || lado > MAX_DIMENSAO_PONTOS) {
                        throw new IOException("Dimensões de página inválidas");
                    }
                }
            }
            return pdf;
        } catch (IOException | RuntimeException e) {
            pdf.close();
            throw e;
        }
    }
}
