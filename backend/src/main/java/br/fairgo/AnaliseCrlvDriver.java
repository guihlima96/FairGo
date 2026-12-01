package br.fairgo;

import br.fairgo.documentos.*;
import br.fairgo.veiculos.CrlvDigital;
import static br.fairgo.veiculos.CrlvDigital.*;
import static org.springframework.http.HttpStatus.*;
import java.io.IOException;
import java.security.*;
import java.time.*;
import java.util.*;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/driver/veiculos")
class AnaliseCrlvDriver {
    record Previa(Documento documento, Valor placa, Valor fabricacao, boolean autenticidadeVerificada, String prova) {}
    private final byte[] chave = new byte[32];
    private final boolean ativo;
    private final TentativasDriver limites;
    private final CadastroCompartilhado cadastros;
    private final JdbcTemplate db;

    AnaliseCrlvDriver(@Value("${fairgo.crlv.homologacao:false}") boolean ativo,
                      @Value("${server.address:127.0.0.1}") String bind, TentativasDriver limites, CadastroCompartilhado cadastros, JdbcTemplate db) {
        if(ativo && !"127.0.0.1".equals(bind)) throw new IllegalArgumentException("Homologação CRLV exige loopback");
        this.ativo=ativo; this.limites=limites; this.cadastros=cadastros; this.db=db;
        new SecureRandom().nextBytes(chave);
    }

    private byte[] entrada(Principal sessao, MultipartFile arquivo) throws IOException {
        if (!ativo) throw new ResponseStatusException(NOT_FOUND);
        limites.limitarOrigem("crlv-homologacao:"+sessao.getName(), 12);
        if (arquivo.getSize()>FormatoDocumento.LIMITE_BYTES) throw new ResponseStatusException(PAYLOAD_TOO_LARGE);
        byte[] bytes=arquivo.getBytes();
        if (!FormatoDocumento.ehPdf(bytes)) throw new ResponseStatusException(BAD_REQUEST);
        return bytes;
    }

    private String prova(String titular, byte[] bytes) {
        try {
            Mac mac=Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(chave,"HmacSHA256"));
            mac.update(titular.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
            return HexFormat.of().formatHex(mac.doFinal(bytes));
        } catch (GeneralSecurityException e) { throw new IllegalStateException(e); }
    }

    private Previa interpretar(String titular, byte[] bytes) {
        try {
            var r=CrlvDigital.extrairCadastro(bytes);
            var ausente=new Valor(Estado.AUSENTE,null,null);
            var placa=r.campos().getOrDefault(Campo.PLACA,ausente);
            var ano=r.campos().getOrDefault(Campo.FABRICACAO,ausente);
            if (placa.estado()==Estado.IDENTIFICADO && !placa.texto().matches(Placa.PADRAO))
                placa=new Valor(Estado.INVALIDO,null,null);
            if (ano.estado()==Estado.IDENTIFICADO && (ano.numero()<1886 ||
                    ano.numero()>Year.now(ZoneId.of("America/Sao_Paulo")).getValue()))
                ano=new Valor(Estado.INVALIDO,null,null);
            return new Previa(r.documento(),placa,ano,false,prova(titular,bytes));
        } catch (PdfSeguro.Ocupado e) { throw new ResponseStatusException(TOO_MANY_REQUESTS); }
          catch (java.net.SocketTimeoutException e) { throw new ResponseStatusException(GATEWAY_TIMEOUT); }
          catch (IOException e) { throw new ResponseStatusException(BAD_REQUEST); }
    }

    @PostMapping("/crlv/analise")
    Previa analisar(@RequestParam MultipartFile arquivo, Principal sessao) throws IOException {
        return interpretar(sessao.getName(),entrada(sessao,arquivo));
    }

    @PutMapping(value="/{id}/crlv",headers="X-FairGo-Analise")
    CadastroCompartilhado.Documento confirmar(@PathVariable UUID id,@RequestParam MultipartFile arquivo,
            @RequestHeader("X-FairGo-Analise") String anterior,@RequestHeader("X-FairGo-Revisao") String revisao,
            Principal sessao) throws IOException {
        if (!ativo) throw new ResponseStatusException(NOT_FOUND);
        var titular=UUID.fromString(sessao.getName());
        byte[] bytes=entrada(sessao,arquivo);
        String esperada=prova(sessao.getName(),bytes);
        if (!MessageDigest.isEqual(esperada.getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                                   anterior.getBytes(java.nio.charset.StandardCharsets.US_ASCII)))
            throw new ResponseStatusException(CONFLICT);
        var p=interpretar(sessao.getName(),bytes);
        if (p.documento()!=Documento.CRLV || p.placa().estado()!=Estado.IDENTIFICADO ||
            p.fabricacao().estado()==Estado.INVALIDO || p.fabricacao().estado()==Estado.AMBIGUO)
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        return cadastros.enviarConferido(CadastroCompartilhado.Alvo.VEICULO,id,CadastroCompartilhado.Tipo.CRLV,
                arquivo,null,null,()->"driver:"+titular,titular,()->{
            var linha=db.queryForMap("""
                SELECT v.placa,d.ano_fabricacao,c.id AS revisao FROM veiculos v
                LEFT JOIN dados_veiculo d ON d.veiculo_id=v.id
                LEFT JOIN documentos_cadastro c ON c.veiculo_id=v.id AND c.tipo='CRLV'
                WHERE v.id=? AND v.motorista_id=?
                """,id,titular);
            if (!p.placa().texto().equals(linha.get("placa")) ||
                (p.fabricacao().numero()!=null && !p.fabricacao().numero().equals(linha.get("ano_fabricacao"))) ||
                !revisao.equals(Objects.toString(linha.get("revisao"),"ausente")))
                throw new ResponseStatusException(CONFLICT);
        });
    }
}
