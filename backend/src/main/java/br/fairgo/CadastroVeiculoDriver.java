package br.fairgo;

import java.security.GeneralSecurityException;
import java.security.Principal;
import java.time.LocalDate;
import java.util.*;
import br.fairgo.documentos.FormatoDocumento;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import br.fairgo.CadastroCompartilhado.*;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/driver")
class CadastroVeiculoDriver {
    record NovoVeiculo(@NotNull @Pattern(regexp=Placa.PADRAO) String placa) {}
    record Veiculo(UUID id, String placa, String situacao, Dados dados, UUID revisaoCrlv) {}

    private final CadastroCompartilhado cadastros;
    private final JdbcTemplate db;
    private final AnaliseCrlvDriver analise;
    private final TentativasUpload uploads;
    private static final String CONSULTA = """
            SELECT v.id,v.placa,v.situacao,d.portas,d.ar_condicionado,d.ano_fabricacao,d.municipio,c.id AS crlv
            FROM veiculos v LEFT JOIN dados_veiculo d ON d.veiculo_id=v.id
            LEFT JOIN documentos_cadastro c ON c.veiculo_id=v.id AND c.tipo='CRLV'
            WHERE v.motorista_id=? AND v.desvinculado_em IS NULL
            """;
    private static final RowMapper<Veiculo> VEICULO = (rs,n) -> new Veiculo(rs.getObject("id",UUID.class),
            rs.getString("placa"),rs.getString("situacao"), rs.getObject("portas") == null ? null :
            new Dados(rs.getInt("portas"), rs.getBoolean("ar_condicionado"),rs.getInt("ano_fabricacao"),
                    rs.getString("municipio")), rs.getObject("crlv",UUID.class));

    CadastroVeiculoDriver(CadastroCompartilhado cadastros, JdbcTemplate db, AnaliseCrlvDriver analise,
                         TentativasUpload uploads) {
        this.cadastros = cadastros;
        this.db = db;
        this.analise = analise;
        this.uploads = uploads;
    }

    @ModelAttribute
    void cabecalhoAnalise(HttpServletResponse res) {
        res.setHeader(AnaliseCrlvDriver.CABECALHO_DISPONIVEL, Boolean.toString(analise.ativo()));
    }

    @PostMapping("/veiculos")
    @ResponseStatus(CREATED)
    public ResultadoCadastro cadastrar(@Valid @RequestBody NovoVeiculo veiculo, Principal sessao) {
        return cadastros.criarVeiculo(UUID.fromString(sessao.getName()), veiculo.placa());
    }

    @GetMapping("/veiculos")
    public List<Veiculo> listar(Principal sessao) {
        return db.query(CONSULTA + " ORDER BY v.placa,v.id", VEICULO, UUID.fromString(sessao.getName()));
    }

    @GetMapping("/veiculos/{id}")
    public Veiculo consultar(@PathVariable UUID id, Principal sessao) {
        return db.query(CONSULTA + " AND v.id=?", VEICULO, UUID.fromString(sessao.getName()), id)
                .stream().findFirst().orElseThrow(() -> new ResponseStatusException(NOT_FOUND));
    }

    @DeleteMapping("/veiculos/{id}")
    @ResponseStatus(NO_CONTENT)
    public void desvincular(@PathVariable UUID id, Principal sessao) {
        UUID motorista = UUID.fromString(sessao.getName());
        cadastros.desvincularVeiculo(id, motorista, () -> "driver:" + motorista);
    }

    @PutMapping("/veiculos/{id}/dados")
    @ResponseStatus(NO_CONTENT)
    public void dados(@PathVariable UUID id, @Valid @RequestBody Dados dados, Principal sessao) {
        UUID motorista = UUID.fromString(sessao.getName());
        cadastros.dados(id, dados, () -> "driver:" + motorista, motorista);
    }

    @PutMapping(value="/me/documentos/{tipo}", consumes="multipart/form-data")
    public Documento documento(@PathVariable Tipo tipo, @RequestParam MultipartFile arquivo,
                @RequestParam(required=false) Boolean ear, @RequestParam(required=false) LocalDate validade,
                Principal sessao) {
        UUID motorista = UUID.fromString(sessao.getName());
        // A cota é reservada antes da titularidade, da sanitização e da transação (o multipart já foi recebido).
        uploads.reservar(motorista);
        return cadastros.enviar(Alvo.MOTORISTA, motorista, tipo, arquivo, ear, validade,
                () -> "driver:" + motorista, motorista);
    }

    @PutMapping(value="/veiculos/{id}/crlv", consumes="multipart/form-data")
    public Documento crlv(@PathVariable UUID id, @RequestParam MultipartFile arquivo,
                          @RequestParam(required=false) LocalDate validade, Principal sessao) {
        UUID motorista = UUID.fromString(sessao.getName());
        uploads.reservar(motorista);
        return cadastros.enviar(Alvo.VEICULO, id, Tipo.CRLV, arquivo, null, validade,
                () -> "driver:" + motorista, motorista);
    }

    @GetMapping("/me/documentos/{tipo}")
    public ResponseEntity<byte[]> consultarDocumento(@PathVariable Tipo tipo, Principal sessao)
            throws GeneralSecurityException {
        UUID motorista = UUID.fromString(sessao.getName());
        return respostaDocumento(cadastros.abrirProprio(Alvo.MOTORISTA, motorista, tipo, motorista));
    }

    @GetMapping("/veiculos/{id}/crlv")
    public ResponseEntity<byte[]> consultarCrlv(@PathVariable UUID id, Principal sessao)
            throws GeneralSecurityException {
        UUID motorista = UUID.fromString(sessao.getName());
        return respostaDocumento(cadastros.abrirProprio(Alvo.VEICULO, id, Tipo.CRLV, motorista));
    }

    private ResponseEntity<byte[]> respostaDocumento(byte[] dados) {
        boolean pdf = FormatoDocumento.ehPdf(dados);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(pdf ? MediaType.APPLICATION_PDF : MediaType.IMAGE_JPEG)
                .body(dados);
    }

    @ExceptionHandler(DuplicateKeyException.class)
    @ResponseStatus(CONFLICT)
    void duplicado() {}
}
