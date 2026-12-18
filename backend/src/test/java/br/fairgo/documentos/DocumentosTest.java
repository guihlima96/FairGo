package br.fairgo.documentos;

import static org.junit.jupiter.api.Assertions.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;

class DocumentosTest {
    private static byte[] pdf(int paginas) throws IOException {
        try (var documento = new PDDocument(); var saida = new ByteArrayOutputStream()) {
            for (int i = 0; i < paginas; i++) documento.addPage(new PDPage());
            documento.save(saida);
            return saida.toByteArray();
        }
    }

    private static byte[] jpeg(int largura, int altura) throws IOException {
        var pixels = new BufferedImage(largura, altura, BufferedImage.TYPE_BYTE_GRAY);
        var saida = new ByteArrayOutputStream();
        ImageIO.write(pixels, "jpeg", saida);
        return saida.toByteArray();
    }

    @Test
    void certificadoDeCursoPodeSerProcessadoProtegidoELidoSemAplicacao() throws Exception {
        byte[] certificado = PdfSeguro.converter(pdf(1));
        try (var documento = Loader.loadPDF(certificado)) {
            assertEquals(1, documento.getNumberOfPages());
        }
        byte[] contexto = "curso/42/certificado".getBytes(StandardCharsets.UTF_8);
        var cifra = new CifraDocumental(new byte[32]);
        byte[] protegido = cifra.cifrar(certificado, contexto);
        assertArrayEquals(certificado, cifra.abrir(protegido, contexto));
        assertFalse(Arrays.equals(Arrays.copyOf(protegido, 12),
                Arrays.copyOf(cifra.cifrar(certificado, contexto), 12)));
        assertThrows(GeneralSecurityException.class, () -> cifra.abrir(protegido, new byte[]{1}));
        byte[] outraChave = new byte[32];
        outraChave[0] = 1;
        assertThrows(GeneralSecurityException.class, () -> new CifraDocumental(outraChave).abrir(protegido, contexto));
        protegido[12] ^= 1;
        assertThrows(GeneralSecurityException.class, () -> cifra.abrir(protegido, contexto));
        assertThrows(IllegalArgumentException.class, () -> new CifraDocumental(new byte[16]));
    }

    @Test
    void imagemRegravadaPreservaDimensoesEAplicaLimites() throws Exception {
        byte[] foto = jpeg(32, 24);
        assertFalse(FormatoDocumento.ehPdf(foto));
        assertEquals(32, ImageIO.read(new ByteArrayInputStream(JpegSeguro.regravar(foto))).getWidth());
        assertThrows(IOException.class, () -> JpegSeguro.regravar(new byte[]{1, 2}));
        assertThrows(IOException.class, () -> JpegSeguro.regravar(jpeg(4000, 2001)));
        byte[] grande = new byte[FormatoDocumento.LIMITE_BYTES + 1];
        assertThrows(IOException.class, () -> JpegSeguro.regravar(grande));
        assertThrows(IOException.class, () -> PdfSeguro.converter(grande));
    }

    @Test
    void falhasDoConversorLiberamVagas() throws Exception {
        byte[] invalido = "%PDF-invalido".getBytes(StandardCharsets.US_ASCII);
        assertTrue(FormatoDocumento.ehPdf(invalido));
        assertThrows(IOException.class, () -> PdfSeguro.converter(invalido));
        assertThrows(IOException.class, () -> PdfSeguro.converter(pdf(11)));
        assertTrue(FormatoDocumento.ehPdf(PdfSeguro.converter(pdf(1))));
    }

    @Test
    void conversoesSimultaneasAplicamContrapressao() throws Exception {
        int pedidos = 6;
        byte[] documento = pdf(10);
        var inicio = new CyclicBarrier(pedidos);
        var pool = Executors.newFixedThreadPool(pedidos);
        try {
            List<Future<Boolean>> respostas = new ArrayList<>();
            for (int i = 0; i < pedidos; i++) {
                respostas.add(pool.submit(() -> {
                    inicio.await(10, TimeUnit.SECONDS);
                    try {
                        return FormatoDocumento.ehPdf(PdfSeguro.converter(documento));
                    } catch (ProcessoPdf.Ocupado e) {
                        return false;
                    }
                }));
            }
            int aceitos = 0;
            for (var resposta : respostas) if (resposta.get(30, TimeUnit.SECONDS)) aceitos++;
            assertTrue(aceitos > 0 && aceitos < pedidos);
        } finally {
            pool.shutdownNow();
        }
    }

    @Test
    void validadorCompartilhadoRejeitaCriptografiaPaginasEDimensoesInvalidas() throws Exception {
        byte[] vazio = new byte[0];
        assertThrows(IOException.class, () -> ValidadorPdf.carregarValidado(vazio));
        assertThrows(IOException.class, () -> PdfSeguro.converter(vazio));
        assertThrows(IOException.class, () -> TextoPdf.lerNoProcessoFilho(vazio));

        byte[] zeroPaginas = pdf(0);
        assertThrows(IOException.class, () -> ValidadorPdf.carregarValidado(zeroPaginas));

        byte[] criptografado;
        try (var doc = new PDDocument(); var out = new ByteArrayOutputStream()) {
            doc.addPage(new PDPage());
            doc.protect(new StandardProtectionPolicy("dono", "usuario", new AccessPermission()));
            doc.save(out);
            criptografado = out.toByteArray();
        }
        assertThrows(IOException.class, () -> ValidadorPdf.carregarValidado(criptografado));
        assertThrows(IOException.class, () -> PdfSeguro.converter(criptografado));
        assertThrows(IOException.class, () -> TextoPdf.lerNoProcessoFilho(criptografado));

        byte[] dimensaoExcessiva = pdfComTamanho(14401f, 200f);
        assertThrows(IOException.class, () -> ValidadorPdf.carregarValidado(dimensaoExcessiva));
        assertThrows(IOException.class, () -> PdfSeguro.converter(dimensaoExcessiva));
        assertThrows(IOException.class, () -> TextoPdf.lerNoProcessoFilho(dimensaoExcessiva));

        // Endurecimento DUP-02: dimensão zero em apenas um eixo agora é rejeitada também por PdfSeguro.
        byte[] larguraZero = pdfComTamanho(0f, 200f);
        assertThrows(IOException.class, () -> ValidadorPdf.carregarValidado(larguraZero));
        assertThrows(IOException.class, () -> PdfSeguro.converter(larguraZero));
        assertThrows(IOException.class, () -> TextoPdf.lerNoProcessoFilho(larguraZero));
    }

    @Test
    void interrupcaoDuranteConversaoPreservaFlagELiberaVaga() throws Exception {
        byte[] valido = pdf(1);
        Thread.currentThread().interrupt();
        try {
            assertThrows(IOException.class, () -> PdfSeguro.converter(valido));
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
        assertTrue(FormatoDocumento.ehPdf(PdfSeguro.converter(valido)));
    }

    @Test
    void jpegComExifRotacionado90GrausECorrigidoAoRegravar() throws Exception {
        byte[] original = jpeg(40, 20);
        // Injeta segmento APP1 EXIF little-endian com tag 0x0112 (Orientation) = 6 (90° CW).
        byte[] app1 = new byte[] {
            (byte) 0xFF, (byte) 0xE1, 0x00, 0x22,
            'E', 'x', 'i', 'f', 0x00, 0x00,
            'I', 'I', 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,
            0x01, 0x00,
            0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00, 0x06, 0x00, 0x00, 0x00,
            0x00, 0x00, 0x00, 0x00
        };
        byte[] comExif = new byte[original.length + app1.length];
        System.arraycopy(original, 0, comExif, 0, 2);
        System.arraycopy(app1, 0, comExif, 2, app1.length);
        System.arraycopy(original, 2, comExif, 2 + app1.length, original.length - 2);

        byte[] corrigido = JpegSeguro.regravar(comExif);
        BufferedImage img = ImageIO.read(new ByteArrayInputStream(corrigido));
        assertNotNull(img);
        assertEquals(20, img.getWidth());
        assertEquals(40, img.getHeight());
    }

    private static byte[] pdfComTamanho(float largura, float altura) throws IOException {
        try (var documento = new PDDocument(); var saida = new ByteArrayOutputStream()) {
            documento.addPage(new PDPage(new PDRectangle(largura, altura)));
            documento.save(saida);
            return saida.toByteArray();
        }
    }
}
