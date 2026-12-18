package br.fairgo.documentos;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PdfVisualizacaoTest {
    private static byte[] pdfComPaginas(int paginas) throws IOException {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            for (int i = 0; i < paginas; i++) {
                doc.addPage(new PDPage());
            }
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] pdfComDimensao(float largura, float altura) throws IOException {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage(new PDRectangle(largura, altura)));
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] pdfProtegido() throws IOException {
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.protect(new StandardProtectionPolicy("segredo", "segredo", new AccessPermission()));
            doc.save(out);
            return out.toByteArray();
        }
    }

    private static boolean ehJpeg(byte[] dados) {
        return dados != null && dados.length >= 3 && dados[0] == (byte) 0xFF && dados[1] == (byte) 0xD8;
    }

    @Test
    void contaERenderizaPdfDeUmaEMultiplasPaginas() throws IOException {
        byte[] uma = pdfComPaginas(1);
        assertEquals(1, PdfVisualizacao.contarPaginas(uma));
        assertTrue(ehJpeg(PdfVisualizacao.renderizarPagina(uma, 1)));

        byte[] tres = pdfComPaginas(3);
        assertEquals(3, PdfVisualizacao.contarPaginas(tres));
        for (int p = 1; p <= 3; p++) {
            assertTrue(ehJpeg(PdfVisualizacao.renderizarPagina(tres, p)));
        }
        assertThrows(IOException.class, () -> PdfVisualizacao.renderizarPagina(tres, 4));
    }

    @Test
    void rejeitaPdfInvalidoProtegidoOuAcimaDosLimites() throws IOException {
        assertThrows(IOException.class, () -> PdfVisualizacao.contarPaginas(new byte[] {1, 2, 3, 4}));
        assertThrows(IOException.class, () -> PdfVisualizacao.contarPaginas(pdfProtegido()));
        assertThrows(IOException.class, () -> PdfVisualizacao.contarPaginas(pdfComPaginas(11)));
        assertThrows(IOException.class, () -> PdfVisualizacao.contarPaginas(pdfComDimensao(14401f, 100f)));
        assertThrows(IOException.class, () -> PdfVisualizacao.contarPaginas(pdfComDimensao(0f, 100f)));
        assertThrows(IllegalArgumentException.class, () -> PdfVisualizacao.renderizarPagina(pdfComPaginas(1), 0));
    }
}
