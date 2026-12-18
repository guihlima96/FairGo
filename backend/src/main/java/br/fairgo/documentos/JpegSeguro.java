package br.fairgo.documentos;

import java.awt.Graphics2D;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.*;
import javax.imageio.stream.*;

public final class JpegSeguro {
    private JpegSeguro() {}

    public static byte[] regravar(byte[] dados) throws IOException {
        FormatoDocumento.conferirEntrada(dados);
        int orientacao = orientacaoExif(dados);
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(dados))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException();
            var reader = readers.next();
            try {
                if (!reader.getFormatName().equalsIgnoreCase("JPEG")) throw new IOException();
                reader.setInput(input, true, true);
                long pixels = (long) reader.getWidth(0) * reader.getHeight(0);
                if (pixels > 8000000) throw new IOException();
                BufferedImage photo = aplicarOrientacao(reader.read(0), orientacao);
                var bytes = new ByteArrayOutputStream();
                try (var out = new MemoryCacheImageOutputStream(bytes)) {
                    if (!ImageIO.write(photo, "jpeg", out)) throw new IOException();
                }
                return bytes.toByteArray();
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage aplicarOrientacao(BufferedImage img, int orientacao) {
        if (orientacao <= 1 || orientacao > 8) return img;
        int w = img.getWidth();
        int h = img.getHeight();
        boolean troca = orientacao >= 5;
        int nw = troca ? h : w;
        int nh = troca ? w : h;
        var tx = new AffineTransform();
        switch (orientacao) {
            case 2 -> { tx.scale(-1, 1); tx.translate(-w, 0); }
            case 3 -> { tx.translate(w, h); tx.rotate(Math.PI); }
            case 4 -> { tx.scale(1, -1); tx.translate(0, -h); }
            case 5 -> { tx.rotate(Math.PI / 2); tx.scale(1, -1); }
            case 6 -> { tx.translate(h, 0); tx.rotate(Math.PI / 2); }
            case 7 -> { tx.scale(-1, 1); tx.translate(-h, 0); tx.translate(0, w); tx.rotate(3 * Math.PI / 2); }
            case 8 -> { tx.translate(0, w); tx.rotate(3 * Math.PI / 2); }
            default -> { return img; }
        }
        int tipo = img.getType() == BufferedImage.TYPE_CUSTOM ? BufferedImage.TYPE_INT_RGB : img.getType();
        var out = new BufferedImage(nw, nh, tipo);
        Graphics2D g = out.createGraphics();
        try {
            g.drawImage(img, tx, null);
        } finally {
            g.dispose();
        }
        return out;
    }

    static int orientacaoExif(byte[] dados) {
        if (dados.length < 4 || (dados[0] & 0xFF) != 0xFF || (dados[1] & 0xFF) != 0xD8) return 1;
        int pos = 2;
        while (pos + 4 <= dados.length) {
            if ((dados[pos] & 0xFF) != 0xFF) break;
            int marcador = dados[pos + 1] & 0xFF;
            if (marcador == 0xDA || marcador == 0xD9) break;
            if (marcador == 0x00 || (marcador >= 0xD0 && marcador <= 0xD7) || marcador == 0x01) {
                pos += 2;
                continue;
            }
            int len = ((dados[pos + 2] & 0xFF) << 8) | (dados[pos + 3] & 0xFF);
            if (len < 2 || pos + 2 + len > dados.length) break;
            if (marcador == 0xE1 && len >= 16
                    && dados[pos + 4] == 'E' && dados[pos + 5] == 'x'
                    && dados[pos + 6] == 'i' && dados[pos + 7] == 'f'
                    && dados[pos + 8] == 0 && dados[pos + 9] == 0) {
                return lerOrientacaoTiff(dados, pos + 10, pos + 2 + len);
            }
            pos += 2 + len;
        }
        return 1;
    }

    private static int lerOrientacaoTiff(byte[] d, int base, int fim) {
        if (base + 8 > fim) return 1;
        boolean le = d[base] == 'I' && d[base + 1] == 'I';
        if (!le && !(d[base] == 'M' && d[base + 1] == 'M')) return 1;
        if (u16(d, base + 2, le) != 42) return 1;
        int ifdOffset = u32(d, base + 4, le);
        if (ifdOffset < 8 || base + ifdOffset + 2 > fim) return 1;
        int ifd = base + ifdOffset;
        int entradas = u16(d, ifd, le);
        for (int i = 0; i < entradas; i++) {
            int entry = ifd + 2 + i * 12;
            if (entry + 12 > fim) break;
            if (u16(d, entry, le) == 0x0112) {
                int tipo = u16(d, entry + 2, le);
                int count = u32(d, entry + 4, le);
                if (tipo == 3 && count == 1) {
                    int val = u16(d, entry + 8, le);
                    return (val >= 1 && val <= 8) ? val : 1;
                }
            }
        }
        return 1;
    }

    private static int u16(byte[] d, int p, boolean le) {
        return le
                ? (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8)
                : ((d[p] & 0xFF) << 8) | (d[p + 1] & 0xFF);
    }

    private static int u32(byte[] d, int p, boolean le) {
        return le
                ? (d[p] & 0xFF) | ((d[p + 1] & 0xFF) << 8) | ((d[p + 2] & 0xFF) << 16) | ((d[p + 3] & 0xFF) << 24)
                : ((d[p] & 0xFF) << 24) | ((d[p + 1] & 0xFF) << 16) | ((d[p + 2] & 0xFF) << 8) | (d[p + 3] & 0xFF);
    }
}
