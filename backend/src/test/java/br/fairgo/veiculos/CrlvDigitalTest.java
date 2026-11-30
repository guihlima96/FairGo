package br.fairgo.veiculos;

import java.io.*;
import java.util.*;
import org.apache.pdfbox.pdmodel.*;
import org.apache.pdfbox.pdmodel.font.*;
import org.apache.pdfbox.pdmodel.encryption.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static br.fairgo.veiculos.CrlvDigital.*;

class CrlvDigitalTest {
    static byte[] pdf(String[] linhas, boolean regional, boolean senha) throws Exception {
        try (var doc = new PDDocument(); var bytes = new ByteArrayOutputStream()) {
            var pagina = new PDPage();
            doc.addPage(pagina);
            try (var out = new PDPageContentStream(doc,pagina)) {
                var fonte = new PDType1Font(Standard14Fonts.FontName.HELVETICA);
                for (int i=linhas.length-1;i>=0;i--) {
                    String[] partes = regional ? linhas[i].split(": ",2) : new String[]{linhas[i]};
                    for (int j=partes.length-1;j>=0;j--) {
                        out.beginText(); out.setFont(fonte,9);
                        out.newLineAtOffset(30+(regional ? i%2*260 : 0),740-(regional ? i/2 : i)*40-j*12);
                        out.showText(partes[j]); out.endText();
                    }
                }
            }
            if (senha) doc.protect(new StandardProtectionPolicy("fixture-owner","fixture-user",new AccessPermission()));
            doc.save(bytes);
            return bytes.toByteArray();
        }
    }

    @Test void doisLayoutsComOrdemInternaInvertida() throws Exception {
        for (boolean regional : List.of(false,true)) {
            String placa = regional ? "ABC1D23" : "ABC1234";
            String[] valores = {placa,"00123456789","TESTE / MODELO / V","2020","2021","AZUL",
                "9BWZZZ377VT004251","GASOLINA","PARTICULAR","5","2026","CIDADE TESTE","SP"};
            var linhas = new ArrayList<String>();
            linhas.add("CRLV-E");
            for (var c : Campo.values()) linhas.add(c.rotulo+": "+valores[c.ordinal()]);
            linhas.add("CPF/CNPJ: DADO FICTICIO");
            var r = extrair(pdf(linhas.toArray(String[]::new),regional,false));
            assertEquals(Documento.CRLV,r.documento());
            for (var c : Campo.values()) {
                var campo = r.campos().get(c);
                assertEquals(Estado.IDENTIFICADO,campo.estado(),c.name());
                assertEquals(valores[c.ordinal()],campo.numero()==null ? campo.texto() : campo.numero().toString());
            }
        }
    }

    @Test void resultadosIncompletosEEntradasInvalidas() throws Exception {
        var r = extrair(pdf(new String[]{"CRLV-E","PLACA: ABC1234","PLACA: ABC1D23","CHASSI: ?"},false,false));
        assertEquals(Estado.AMBIGUO,r.campos().get(Campo.PLACA).estado());
        assertEquals(Estado.INVALIDO,r.campos().get(Campo.CHASSI).estado());
        assertEquals(Estado.AUSENTE,r.campos().get(Campo.RENAVAM).estado());
        assertEquals(Documento.SEM_TEXTO,extrair(pdf(new String[0],false,false)).documento());
        assertEquals(Documento.NAO_RECONHECIDO,extrair(pdf(new String[]{"CERTIFICADO"},false,false)).documento());
        assertEquals(Documento.ILEGIVEL,extrair(pdf(new String[]{"CRLV-E"},false,true)).documento());
        assertEquals(Documento.ILEGIVEL,extrair("%PDF-incompleto".getBytes()).documento());
        assertThrows(IOException.class,()->extrair(new byte[4194305]));
    }
}
