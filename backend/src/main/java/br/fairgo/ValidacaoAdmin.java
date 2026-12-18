package br.fairgo;

import br.fairgo.documentos.FormatoDocumento;
import br.fairgo.documentos.PdfVisualizacao;
import br.fairgo.documentos.ProcessoPdf;

import java.io.IOException;
import java.net.SocketTimeoutException;
import java.security.*;
import java.time.*;
import java.util.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.http.*;
import org.springframework.transaction.annotation.Transactional;
import br.fairgo.CadastroCompartilhado.*;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;

@RestController
@RequestMapping("/api/admin/validacao")
class ValidacaoAdmin {
    enum Resultado { APROVADO, REJEITADO }
    record Decisao(@NotNull Resultado situacao, @NotBlank @Size(max=500) String motivo,
                   Boolean identidadeConferida, @Size(max=5) Set<UUID> documentosConferidos,
                   @Valid MotivoPublico.Selecao orientacao) {}
    record Opcao(String codigo, String mensagem, List<Tipo> documentos) {}

    @GetMapping("/motivos-publicos/{alvo}")
    public List<Opcao> motivos(@PathVariable Alvo alvo) {
        return Arrays.stream(MotivoPublico.values()).filter(m -> m.aceita(alvo))
                .map(m -> new Opcao(m.name(), m.mensagem, m.documentos(alvo))).toList();
    }
    private final JdbcTemplate db;
    private final Cofre cofre;
    private final CadastroCompartilhado cadastros;
    private static final ZoneId FUSO = ZoneId.of("America/Sao_Paulo");

    ValidacaoAdmin(JdbcTemplate db, Cofre cofre, CadastroCompartilhado cadastros) {
        this.db = db;
        this.cofre = cofre;
        this.cadastros = cadastros;
    }

    @PutMapping("/VEICULO/{id}/dados")
    @Transactional
    @ResponseStatus(NO_CONTENT)
    public void dados(@PathVariable UUID id, @Valid @RequestBody Dados dados, Principal admin) {
        cadastros.dados(id, dados, admin, null);
    }

    @PutMapping(value="/{alvo}/{id}/documentos/{tipo}", consumes="multipart/form-data")
    public Documento enviar(@PathVariable Alvo alvo, @PathVariable UUID id, @PathVariable Tipo tipo,
                    @RequestParam MultipartFile arquivo, @RequestParam(required=false) Boolean ear,
                    @RequestParam(required=false) LocalDate validade, Principal admin) {
        return cadastros.enviar(alvo,id,tipo,arquivo,ear,validade,admin,null);
    }

    record ItemFila(UUID id, Alvo tipo, String descricao, String situacao, boolean prontoParaAnalise,
                    Set<Tipo> enviados, Set<Tipo> ausentes, Boolean dadosTecnicosPresentes, String codigoPublico,
                    Boolean desvinculado) {}

    @GetMapping("/fila")
    public List<ItemFila> fila(@RequestParam(defaultValue="false") boolean incluirDesvinculados) {
        return db.query("""
                SELECT u.id, 'MOTORISTA' AS alvo, u.nome AS descricao, u.situacao, NULL::boolean AS tecnicos,
                       ARRAY(SELECT d.tipo FROM documentos_cadastro d WHERE d.motorista_id=u.id) AS tipos, r.codigo_publico,
                       NULL::boolean AS desvinculado
                FROM usuarios u LEFT JOIN orientacao_rejeicao_atual r ON r.motorista_id=u.id
                WHERE u.perfil='MOTORISTA'
                UNION ALL
                SELECT v.id, 'VEICULO', v.placa, v.situacao, t.veiculo_id IS NOT NULL,
                       ARRAY(SELECT d.tipo FROM documentos_cadastro d WHERE d.veiculo_id=v.id), r.codigo_publico,
                       v.desvinculado_em IS NOT NULL AS desvinculado
                FROM veiculos v LEFT JOIN dados_veiculo t ON t.veiculo_id=v.id
                LEFT JOIN orientacao_rejeicao_atual r ON r.veiculo_id=v.id
                WHERE v.desvinculado_em IS NULL OR ?
                ORDER BY alvo, descricao, id
                """, (r,n) -> {
            Alvo alvo = Alvo.valueOf(r.getString("alvo"));
            var ausentes = CadastroCompartilhado.obrigatorios(alvo);
            var enviados = EnumSet.noneOf(Tipo.class);
            for (String nome : (String[]) r.getArray("tipos").getArray()) {
                Tipo tipo = Tipo.valueOf(nome);
                if (ausentes.remove(tipo)) enviados.add(tipo);
            }
            Boolean tecnicos = r.getObject("tecnicos", Boolean.class);
            Boolean desvinculado = r.getObject("desvinculado", Boolean.class);
            return new ItemFila(r.getObject("id", UUID.class), alvo, r.getString("descricao"),
                    r.getString("situacao"),
                    ausentes.isEmpty() && !Boolean.FALSE.equals(tecnicos) && !Boolean.TRUE.equals(desvinculado),
                    enviados, ausentes, tecnicos, r.getString("codigo_publico"), desvinculado);
        }, incluirDesvinculados);
    }

    @GetMapping("/pendentes")
    public List<Map<String,Object>> pendentes() {
        return db.queryForList("""
                SELECT id, 'MOTORISTA' AS tipo, nome AS descricao FROM usuarios
                WHERE perfil='MOTORISTA' AND situacao='PENDENTE'
                UNION ALL
                SELECT id, 'VEICULO' AS tipo, placa AS descricao FROM veiculos
                WHERE situacao='PENDENTE' AND desvinculado_em IS NULL
                ORDER BY tipo, descricao, id
                """);
    }

    @GetMapping("/{alvo}/{id}")
    public Map<String,Object> consultar(@PathVariable Alvo alvo, @PathVariable UUID id) {
        String situacao = cadastros.estado(alvo,id,false);
        var detalhe = new LinkedHashMap<String,Object>();
        detalhe.put("nomeMotorista", "");
        if (alvo == Alvo.MOTORISTA) detalhe.putAll(db.queryForMap(
                "SELECT nome AS \"nomeMotorista\", versao_nome AS \"versaoNome\" FROM usuarios WHERE id=?", id));
        if (alvo == Alvo.VEICULO) {
            var vinculo = db.queryForMap("SELECT desvinculado_em, desvinculado_por FROM veiculos WHERE id=?", id);
            var em = vinculo.get("desvinculado_em");
            detalhe.put("desvinculado", em != null);
            if (em != null) {
                detalhe.put("desvinculadoEm", ((java.sql.Timestamp) em).toInstant());
                detalhe.put("desvinculadoPor", vinculo.get("desvinculado_por"));
            }
        }
        var docs = documentos(alvo, id);
        detalhe.put("revisoesConferidasAnteriores", revisoesConferidasAnteriores(alvo, id, docs));
        if (alvo == Alvo.MOTORISTA) {
            detalhe.put("identidadeConferidaVigente", identidadeConferidaVigente(id));
        }
        detalhe.putAll(Map.of("situacao",situacao, "documentos",docs,
                "dadosVeiculo", alvo == Alvo.VEICULO ? db.queryForList(
                "SELECT portas, ar_condicionado, ano_fabricacao, municipio FROM dados_veiculo WHERE veiculo_id=?",id) : List.of()));
        return detalhe;
    }

    private List<UUID> revisoesConferidasAnteriores(Alvo alvo, UUID id, List<Documento> docs) {
        if (docs.isEmpty()) return List.of();
        var rows = db.queryForList("SELECT revisoes_conferidas FROM decisoes_cadastro WHERE " + alvo.coluna
                + "=? AND situacao='APROVADO' ORDER BY sequencia DESC LIMIT 1", id);
        if (rows.isEmpty()) return List.of();
        Object raw = rows.getFirst().get("revisoes_conferidas");
        if (!(raw instanceof java.sql.Array sqlArray)) return List.of();
        try {
            Object array = sqlArray.getArray();
            if (!(array instanceof Object[] items)) return List.of();
            var aprovadas = new HashSet<UUID>();
            for (Object item : items) {
                if (item instanceof UUID uuid) aprovadas.add(uuid);
            }
            return docs.stream().map(Documento::id).filter(aprovadas::contains).toList();
        } catch (java.sql.SQLException e) {
            return List.of();
        }
    }

    private boolean identidadeConferidaVigente(UUID motorista) {
        var rows = db.queryForList("""
                SELECT c.resultado
                FROM conferencias_identidade c
                JOIN identidade_motorista_atual i ON i.id=c.motorista_id
                WHERE c.motorista_id=? AND c.versao_nome=i.versao_nome
                  AND c.revisao_cnh=i.revisao_cnh AND c.revisao_foto=i.revisao_foto
                ORDER BY c.sequencia DESC LIMIT 1
                """, motorista);
        return !rows.isEmpty() && "CONFERE".equals(rows.getFirst().get("resultado"));
    }

    private List<Documento> documentos(Alvo alvo, UUID id) {
        return db.query("SELECT id,tipo,validade,ear FROM documentos_cadastro WHERE " + alvo.coluna + "=? ORDER BY tipo",
                (r,n) -> new Documento(r.getObject("id",UUID.class),Tipo.valueOf(r.getString("tipo")),
                        r.getObject("validade",LocalDate.class),r.getObject("ear",Boolean.class)), id);
    }

    @GetMapping("/{alvo}/{id}/documentos/{revisao}")
    public ResponseEntity<byte[]> imagem(@PathVariable Alvo alvo, @PathVariable UUID id,
                              @PathVariable UUID revisao) throws GeneralSecurityException {
        byte[] dados = abrirDocumento(alvo, id, revisao);
        boolean pdf = FormatoDocumento.ehPdf(dados);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(pdf ? MediaType.APPLICATION_PDF : MediaType.IMAGE_JPEG)
                .header("Content-Disposition", pdf ? "attachment; filename=documento.pdf" : "attachment; filename=documento.jpg")
                .body(dados);
    }

    record PaginasPdf(int totalPaginas) {}

    @GetMapping("/{alvo}/{id}/documentos/{revisao}/paginas")
    public ResponseEntity<PaginasPdf> paginasPdf(@PathVariable Alvo alvo, @PathVariable UUID id,
                                                 @PathVariable UUID revisao) throws GeneralSecurityException {
        byte[] dados = abrirDocumento(alvo, id, revisao);
        if (!FormatoDocumento.ehPdf(dados)) throw new ResponseStatusException(BAD_REQUEST, "Documento não é PDF");
        try {
            int total = PdfVisualizacao.contarPaginas(dados);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new PaginasPdf(total));
        } catch (ProcessoPdf.Ocupado e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Processamento ocupado");
        } catch (SocketTimeoutException e) {
            throw new ResponseStatusException(GATEWAY_TIMEOUT, "Tempo excedido ao processar documento");
        } catch (IOException e) {
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY, "PDF inválido ou protegido");
        }
    }

    @GetMapping("/{alvo}/{id}/documentos/{revisao}/paginas/{pagina}")
    public ResponseEntity<byte[]> paginaPdf(@PathVariable Alvo alvo, @PathVariable UUID id,
                                            @PathVariable UUID revisao, @PathVariable int pagina)
            throws GeneralSecurityException {
        if (pagina < 1 || pagina > 10) throw new ResponseStatusException(BAD_REQUEST, "Página inválida");
        byte[] dados = abrirDocumento(alvo, id, revisao);
        if (!FormatoDocumento.ehPdf(dados)) throw new ResponseStatusException(BAD_REQUEST, "Documento não é PDF");
        try {
            byte[] jpeg = PdfVisualizacao.renderizarPagina(dados, pagina);
            return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                    .contentType(MediaType.IMAGE_JPEG)
                    .body(jpeg);
        } catch (ProcessoPdf.Ocupado e) {
            throw new ResponseStatusException(SERVICE_UNAVAILABLE, "Processamento ocupado");
        } catch (SocketTimeoutException e) {
            throw new ResponseStatusException(GATEWAY_TIMEOUT, "Tempo excedido ao processar página");
        } catch (ProcessoPdf.SaidaExcedida e) {
            throw new ResponseStatusException(PAYLOAD_TOO_LARGE, "Página acima do limite");
        } catch (IOException | IllegalArgumentException e) {
            throw new ResponseStatusException(UNPROCESSABLE_ENTITY, "Página ou PDF inválido");
        }
    }

    private byte[] abrirDocumento(Alvo alvo, UUID id, UUID revisao) throws GeneralSecurityException {
        var rows = db.queryForList("SELECT tipo, formato, imagem_cifrada FROM documentos_cadastro WHERE "
                + alvo.coluna + "=? AND id=?", id, revisao);
        if (rows.isEmpty()) throw new ResponseStatusException(NOT_FOUND);
        var row = rows.get(0);
        return cofre.abrir((byte[]) row.get("imagem_cifrada"), id, (String) row.get("tipo"), (String) row.get("formato"));
    }

    @PostMapping("/{alvo}/{id}/decisoes")
    @Transactional
    @ResponseStatus(CREATED)
    public void decidir(@PathVariable Alvo alvo, @PathVariable UUID id, @Valid @RequestBody Decisao decisao,
                        Principal admin) {
        if (!cadastros.estado(alvo,id,true).equals("PENDENTE")) throw new ResponseStatusException(CONFLICT);
        MotivoPublico.Selecao orientacao = decisao.orientacao();
        if (orientacao != null) {
            if (decisao.situacao() != Resultado.REJEITADO) throw new ResponseStatusException(BAD_REQUEST);
            validarOrientacao(alvo, id, orientacao);
        }
        if (decisao.situacao() == Resultado.APROVADO) {
            var docs = documentos(alvo,id);
            var exigidos = CadastroCompartilhado.obrigatorios(alvo);
            var conferidos = decisao.documentosConferidos();
            var atuais = docs.stream().map(Documento::id).toList();
            if (conferidos == null || !atuais.containsAll(conferidos)
                    || (alvo == Alvo.MOTORISTA && !Boolean.TRUE.equals(decisao.identidadeConferida())))
                throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
            for (Documento doc : docs) {
                if (!exigidos.remove(doc.tipo())) continue;
                if (!conferidos.contains(doc.id()) || Boolean.FALSE.equals(doc.ear())
                        || (doc.validade() != null && doc.validade().isBefore(LocalDate.now(FUSO))))
                    throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
            }
            if (!exigidos.isEmpty()) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
            if (alvo == Alvo.VEICULO && !veiculoElegivel(id)) throw new ResponseStatusException(UNPROCESSABLE_ENTITY);
        }
        cadastros.registrar(alvo,id,decisao.situacao().name(),decisao.motivo().strip(),admin,
                decisao.situacao() == Resultado.APROVADO
                        ? decisao.documentosConferidos().toArray(UUID[]::new) : null,
                orientacao);
    }

    private void validarOrientacao(Alvo alvo, UUID id, MotivoPublico.Selecao orientacao) {
        MotivoPublico motivo;
        try {
            motivo = MotivoPublico.valueOf(orientacao.codigo());
        } catch (IllegalArgumentException e) {
            throw new ResponseStatusException(BAD_REQUEST);
        }
        if (!motivo.aceita(alvo)) throw new ResponseStatusException(BAD_REQUEST);
        var tipos = motivo.documentos(alvo);
        if (tipos.isEmpty()) {
            if (orientacao.documento() != null || orientacao.revisao() != null)
                throw new ResponseStatusException(BAD_REQUEST);
            return;
        }
        if (orientacao.revisao() == null || tipos.stream().noneMatch(t -> t.name().equals(orientacao.documento())))
            throw new ResponseStatusException(BAD_REQUEST);
        if (documentos(alvo,id).stream().noneMatch(d -> d.id().equals(orientacao.revisao())
                && d.tipo().name().equals(orientacao.documento()))) throw new ResponseStatusException(CONFLICT);
    }

    private boolean veiculoElegivel(UUID id) {
        Year referencia = Year.now(FUSO);
        return db.query("""
                SELECT v.portas, v.ar_condicionado, v.ano_fabricacao, m.idade_maxima
                FROM dados_veiculo v LEFT JOIN limites_municipais m ON m.ibge=v.municipio
                WHERE v.veiculo_id=?
                """, rs -> {
                    if (!rs.next()) return false;
                    var veiculo = new ElegibilidadeVeicular(rs.getInt("portas"),
                            rs.getBoolean("ar_condicionado"), rs.getInt("ano_fabricacao"));
                    return veiculo.elegivel(referencia, rs.getObject("idade_maxima", Integer.class));
                }, id);
    }

    @GetMapping("/{alvo}/{id}/historico")
    public List<Map<String,Object>> historico(@PathVariable Alvo alvo, @PathVariable UUID id) {
        cadastros.estado(alvo,id,false);
        return db.query("SELECT sequencia,situacao,motivo,responsavel,data,revisoes_conferidas,codigo_publico,documento_publico,revisao_afetada FROM decisoes_cadastro WHERE "
                + alvo.coluna + "=? ORDER BY sequencia", (rs, n) -> {
                    var evento = new LinkedHashMap<String,Object>();
                    for (String campo : List.of("sequencia","situacao","motivo","responsavel","data","codigo_publico","documento_publico","revisao_afetada"))
                        evento.put(campo, rs.getObject(campo));
                    var revisoes = rs.getArray("revisoes_conferidas");
                    evento.put("revisoes_conferidas", revisoes == null ? null : revisoes.getArray());
                    return evento;
                },id);
    }
}
