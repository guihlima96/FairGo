const el = id => document.getElementById(id);
const main = document.querySelector("main");
const nomes = {MOTORISTA: "Motorista", VEICULO: "Veículo"};
let selecionado;
let imagemUrl;
let pdfUrl;
let ocupado = false;
let saindo = false;
let sessaoAtiva = false;
let sessaoAtual = null;
let geracaoSessao = 0;
let geracaoVisor = 0;
let controladorVisor = null;
let documentoVisor = null;
const niveisZoom = [50, 75, 100, 125, 150, 200];
let zoomModoAjustado = true;
let zoomIndice = 2;
let controladorSessao = new AbortController();
const canalSessao = typeof BroadcastChannel === "function" ? new BroadcastChannel("fairgo_admin_sessao") : null;

function lerCsrf() {
    for (const parte of document.cookie.split(";")) {
        const [nome, ...resto] = parte.trim().split("=");
        if (nome === "XSRF-TOKEN") return decodeURIComponent(resto.join("="));
    }
    return "";
}
function encerrarSessaoLocal(notificar = true) {
    if (!sessaoAtiva && geracaoSessao > 0) return;
    sessaoAtiva = false;
    sessaoAtual = null;
    geracaoSessao++;
    controladorSessao.abort();
    controladorSessao = new AbortController();
    limpar();
    el("adminIdentificacao").textContent = "";
    main.hidden = true;
    if (notificar && canalSessao) canalSessao.postMessage({tipo: "logout"});
    window.location.replace("/admin/login.html");
}
if (canalSessao) {
    canalSessao.onmessage = evento => {
        const dados = evento.data;
        if (!dados || !sessaoAtiva) return;
        if (dados.tipo === "logout" || (dados.tipo === "login" && sessaoAtual
                && (dados.identificador !== sessaoAtual.identificador || dados.contexto !== sessaoAtual.contexto))) {
            encerrarSessaoLocal(false);
        }
    };
}
async function garantirContextoSessao() {
    const geracao = geracaoSessao;
    const resposta = await fetch("/api/admin/auth/sessao", {
        credentials: "same-origin",
        cache: "no-store",
        signal: controladorSessao.signal
    });
    if (geracao !== geracaoSessao || !sessaoAtiva) throw new Error("Sessão encerrada.");
    if (!resposta.ok) {
        encerrarSessaoLocal(false);
        throw new Error("Sessão administrativa expirada ou encerrada.");
    }
    const atual = await resposta.json();
    if (geracao !== geracaoSessao || !sessaoAtiva) throw new Error("Sessão encerrada.");
    if (!sessaoAtual || atual.identificador !== sessaoAtual.identificador || atual.contexto !== sessaoAtual.contexto) {
        encerrarSessaoLocal(false);
        throw new Error("Contexto administrativo alterado em outra aba.");
    }
}

function aplicarZoom() {
    const img = el("imagem");
    img.classList.remove("ajustado", "zoom-50", "zoom-75", "zoom-100", "zoom-125", "zoom-150", "zoom-200");
    if (zoomModoAjustado) {
        img.classList.add("ajustado");
        el("indicadorZoom").textContent = "Ajustado";
    } else {
        const pct = niveisZoom[zoomIndice];
        img.classList.add("zoom-" + pct);
        el("indicadorZoom").textContent = pct + "%";
    }
    el("zoomMenos").disabled = !zoomModoAjustado && zoomIndice === 0;
    el("zoomMais").disabled = !zoomModoAjustado && zoomIndice === niveisZoom.length - 1;
}
function fecharImagem() {
    geracaoVisor++;
    if (controladorVisor) {
        controladorVisor.abort();
        controladorVisor = null;
    }
    documentoVisor = null;
    el("visor").hidden = true;
    el("visorTitulo").textContent = "";
    el("visorEstado").textContent = "";
    el("controlesPagina").hidden = true;
    el("indicadorPagina").textContent = "";
    el("pdf").removeAttribute("href");
    el("pdf").hidden = true;
    el("imagem").hidden = true;
    el("imagem").removeAttribute("src");
    if (imagemUrl) URL.revokeObjectURL(imagemUrl);
    imagemUrl = null;
    if (pdfUrl) URL.revokeObjectURL(pdfUrl);
    pdfUrl = null;
    zoomModoAjustado = true;
    zoomIndice = 2;
    aplicarZoom();
}
function contextoVisorValido(geracaoLocal, contextoEsperado, cadastroTipo, cadastroId, docId) {
    return geracaoLocal === geracaoVisor
        && sessaoAtiva
        && sessaoAtual?.contexto === contextoEsperado
        && selecionado?.tipo === cadastroTipo
        && selecionado?.id === cadastroId
        && documentoVisor?.docId === docId;
}
async function exibirBlobImagem(blob, alt, geracaoLocal) {
    const url = URL.createObjectURL(blob);
    const img = el("imagem");
    img.hidden = false;
    img.src = url;
    img.alt = alt;
    try {
        await img.decode();
    } catch {
        URL.revokeObjectURL(url);
        throw new Error("Não foi possível abrir a imagem.");
    }
    if (geracaoLocal !== geracaoVisor || !sessaoAtiva) {
        URL.revokeObjectURL(url);
        return false;
    }
    if (imagemUrl) URL.revokeObjectURL(imagemUrl);
    imagemUrl = url;
    aplicarZoom();
    return true;
}
function mensagemErroVisor(erro) {
    if (erro?.name === "TimeoutError") return "Tempo limite esgotado ao carregar o documento. Tente novamente.";
    return erro?.message || "Não foi possível abrir o documento.";
}
async function carregarPaginaPdf(pagina, geracaoLocal) {
    if (!documentoVisor || geracaoLocal !== geracaoVisor) return;
    const {rota, docId, tipoDoc, totalPaginas, conferirCheckbox, cadastroTipo, cadastroId, contextoEsperado} = documentoVisor;
    el("visorEstado").textContent = "Carregando página " + pagina + " de " + totalPaginas + "…";
    el("paginaAnterior").disabled = true;
    el("proximaPagina").disabled = true;
    const sinal = controladorVisor?.signal;
    try {
        const resp = await api(rota + "/documentos/" + docId + "/paginas/" + pagina, {signal: sinal, erroVisor: true});
        const blob = await resp.blob();
        if (!contextoVisorValido(geracaoLocal, contextoEsperado, cadastroTipo, cadastroId, docId)) return;
        if (blob.type !== "image/jpeg") throw new Error("Formato de página inesperado.");
        const exibido = await exibirBlobImagem(blob, tipoDoc + " · página " + pagina + " de " + totalPaginas, geracaoLocal);
        if (!exibido || !contextoVisorValido(geracaoLocal, contextoEsperado, cadastroTipo, cadastroId, docId)) return;
        documentoVisor.paginaAtual = pagina;
        el("controlesPagina").hidden = false;
        el("indicadorPagina").textContent = "Página " + pagina + " de " + totalPaginas;
        el("paginaAnterior").disabled = pagina <= 1;
        el("proximaPagina").disabled = pagina >= totalPaginas;
        el("visorEstado").textContent = "";
        conferirCheckbox.disabled = false;
        el("aviso").textContent = "Documento aberto.";
    } catch (erro) {
        if (erro?.name === "AbortError" || !contextoVisorValido(geracaoLocal, contextoEsperado, cadastroTipo, cadastroId, docId)) {
            return;
        }
        el("paginaAnterior").disabled = documentoVisor.paginaAtual <= 1;
        el("proximaPagina").disabled = documentoVisor.paginaAtual >= totalPaginas;
        const msg = mensagemErroVisor(erro);
        el("visorEstado").textContent = msg;
        el("aviso").textContent = msg;
    }
}
function limparDetalhe() {
    fecharImagem();
    selecionado = null;
    el("resultado").hidden = true;
    el("documentos").replaceChildren();
    el("historico").replaceChildren();
    el("conferencias").replaceChildren();
    el("conferencia").reset();
    el("motivo").value = "";
}
function limpar() {
    limparDetalhe();
    limparFila();
    el("busca").reset();
    el("aviso").textContent = "";
}
async function executar(acao) {
    if (ocupado || !sessaoAtiva) return;
    const geracao = geracaoSessao;
    ocupado = true;
    main.inert = true;
    el("aviso").textContent = "Carregando…";
    try {
        await garantirContextoSessao();
        await acao();
    } catch (erro) {
        if (geracao === geracaoSessao && sessaoAtiva) {
            el("aviso").textContent = erro.message;
        }
    } finally {
        if (geracao === geracaoSessao && sessaoAtiva) {
            main.inert = false;
            ocupado = false;
        }
    }
}
async function api(caminho, opcoes = {}) {
    const geracao = geracaoSessao;
    const metodo = (opcoes.method || "GET").toUpperCase();
    const cabecalhos = {"X-FairGo-Admin-Contexto": sessaoAtual?.contexto || "", ...opcoes.headers};
    if (metodo !== "GET" && metodo !== "HEAD") {
        cabecalhos["X-XSRF-TOKEN"] = lerCsrf();
    }
    const sinais = [controladorSessao.signal, AbortSignal.timeout(20000)];
    if (opcoes.signal) sinais.push(opcoes.signal);
    const sinal = AbortSignal.any
        ? AbortSignal.any(sinais)
        : AbortSignal.timeout(20000);
    const resposta = await fetch("/api/admin/validacao/" + caminho, {
        ...opcoes, credentials: "same-origin", cache: "no-store", signal: sinal,
        headers: cabecalhos
    });
    if (geracao !== geracaoSessao || !sessaoAtiva) {
        throw new Error("Sessão administrativa encerrada.");
    }
    if (!resposta.ok) {
        if (resposta.status === 401) {
            encerrarSessaoLocal(false);
            throw new Error("Sessão administrativa expirada ou encerrada.");
        }
        const mensagens = {401: "Sessão administrativa expirada ou encerrada.",
            403: "Falha de verificação CSRF. Recarregue a página.",
            404: "Cadastro ou documento indisponível. Atualize a consulta.",
            409: "Os dados ou a situação mudaram. Consulte novamente antes de registrar.",
            413: "O documento excede o limite de tamanho para exibição.",
            422: opcoes.erroVisor ? "Documento PDF inválido ou protegido." : "Confira os documentos atuais e os requisitos de elegibilidade.",
            400: opcoes.erroVisor ? "Formato de documento inválido para visualização." : "Solicitação inválida.",
            503: "Processamento documental ocupado. Tente novamente em instantes.",
            504: "Tempo excedido ao processar o documento. Tente novamente."};
        throw new Error(mensagens[resposta.status] || "Falha na solicitação. Consulte novamente.");
    }
    return resposta;
}
function item(lista, texto) {
    const li = document.createElement("li");
    li.textContent = texto;
    el(lista).append(li);
    return li;
}
function botao(texto, acao) {
    const b = document.createElement("button");
    b.type = "button";
    b.textContent = texto;
    b.onclick = () => executar(acao);
    return b;
}
const grupos = ["incompletos", "prontos", "aprovados", "rejeitados", "desvinculados"];
let linhasFila = null;
let versaoFila = 0;
let atualizando = false;

function limparFila() {
    versaoFila++;
    linhasFila = null;
    for (const grupo of grupos) {
        el(grupo).replaceChildren();
        document.querySelector('[data-total="' + grupo + '"]').textContent = "";
    }
}
function mostrarFila() {
    if (!linhasFila) return;
    const contagens = Object.fromEntries(grupos.map(g => [g, 0]));
    for (const grupo of grupos) el(grupo).replaceChildren();
    for (const cadastro of linhasFila) {
        if (el("filtro").value && el("filtro").value !== cadastro.tipo) continue;
        const grupo = cadastro.desvinculado ? "desvinculados" : cadastro.situacao === "PENDENTE"
            ? (cadastro.prontoParaAnalise ? "prontos" : "incompletos") : cadastro.situacao.toLowerCase() + "s";
        contagens[grupo]++;
        const nome = nomes[cadastro.tipo] + " · " + cadastro.descricao;
        const linha = item(grupo, "");
        linha.append(botao(nome, () => consultar(cadastro.tipo, cadastro.id, nome)));
        const evidencias = document.createElement("small");
        evidencias.style.display = "block";
        evidencias.textContent = "Enviados: " + (cadastro.enviados.join(", ") || "nenhum") +
            ". Ausentes: " + (cadastro.ausentes.join(", ") || "nenhum") + "." +
            (cadastro.tipo === "VEICULO" ? " Dados técnicos " + (cadastro.dadosTecnicosPresentes ? "presentes." : "ausentes.") : "") +
            (cadastro.desvinculado ? " (Desvinculado)" : "");
        linha.append(evidencias);
        if (cadastro.codigoPublico) linha.append("Motivo público: " + cadastro.codigoPublico);
    }
    for (const grupo of grupos) document.querySelector('[data-total="' + grupo + '"]').textContent = contagens[grupo];
}
async function fila() {
    const versao = ++versaoFila;
    const linhas = await (await api("fila?incluirDesvinculados=true")).json();
    if (versao !== versaoFila) return;
    if (JSON.stringify(linhas) === JSON.stringify(linhasFila)) return;
    linhasFila = linhas;
    mostrarFila();
}
el("filtro").onchange = mostrarFila;
setInterval(async () => {
    if (!sessaoAtiva || !linhasFila || ocupado || atualizando || document.hidden) return;
    atualizando = true;
    try {
        await garantirContextoSessao();
        await fila();
    } catch (erro) {
        el("aviso").textContent = erro.message;
    } finally {
        atualizando = false;
    }
}, 15000);
async function consultar(tipo, id, nome, opcoes = {}) {
    const {preservarConferencias} = opcoes;
    limparDetalhe();
    const rota = tipo + "/" + encodeURIComponent(id);
    const cadastro = await (await api(rota)).json();
    const historico = await (await api(rota + "/historico")).json();
    const motivos = cadastro.situacao === "PENDENTE" ? await (await api("motivos-publicos/" + tipo)).json() : [];
    selecionado = {tipo, id, nome, rota, versaoNome: cadastro.versaoNome, motivos, documentos: cadastro.documentos};
    el("codigoPublico").replaceChildren(new Option("Selecione para rejeitar", ""));
    for (const m of motivos) el("codigoPublico").add(new Option(m.codigo.replaceAll("_", " "), m.codigo));
    mostrarOrientacao();
    el("conferencia").hidden = tipo !== "MOTORISTA";
    if (tipo === "MOTORISTA") {
        const eventos = await (await api(rota + "/conferencias-identidade")).json();
        const ultimo = eventos[0];
        const revisao = tipoDoc => cadastro.documentos.find(d => d.tipo === tipoDoc)?.id;
        const vigente = ultimo && ultimo.versaoNome === cadastro.versaoNome
            && ultimo.revisaoCnh === revisao("CNH") && ultimo.revisaoFoto === revisao("FOTO_PERFIL");
        el("vigencia").textContent = vigente ? "Resultado vigente: " + ultimo.resultado : "Sem conferência vigente.";
        for (const h of eventos) item("conferencias", [new Date(h.autoria.data).toLocaleString("pt-BR"),
            h.autoria.responsavel, h.resultado, h.nomeConferido, "versão " + h.versaoNome,
            "CNH " + h.revisaoCnh, "Foto " + h.revisaoFoto].join(" · "));
    }
    el("titulo").textContent = cadastro.nomeMotorista || nome;
    el("identidade").checked = tipo === "MOTORISTA" && Boolean(cadastro.identidadeConferidaVigente);
    el("identificacao").hidden = tipo !== "MOTORISTA";
    el("situacao").textContent = "Situação: " + cadastro.situacao + (cadastro.desvinculado ? " (Desvinculado)" : "");
    const municipiosConhecidos = {"3549904": "São José dos Campos - SP"};
    const v = cadastro.dadosVeiculo[0];
    const municipioTexto = v ? (municipiosConhecidos[v.municipio] ? municipiosConhecidos[v.municipio] + " (" + v.municipio + ")" : "IBGE " + v.municipio) : "";
    el("dados").textContent = v ? v.portas + " portas · Ar-condicionado: " + (v.ar_condicionado ? "sim" : "não")
        + " · Fabricação: " + v.ano_fabricacao + " · Município: " + municipioTexto : "";
    const pendente = cadastro.situacao === "PENDENTE" && !cadastro.desvinculado;
    const conferidasAnteriores = new Set(cadastro.revisoesConferidasAnteriores || []);
    for (const doc of cadastro.documentos) {
        const jaConferida = conferidasAnteriores.has(doc.id);
        const linha = item("documentos", doc.tipo + (doc.validade ? " · Validade: " + doc.validade : "")
            + (doc.ear == null ? "" : " · EAR: " + (doc.ear ? "sim" : "não"))
            + (jaConferida ? " · Conferência anterior válida" : (pendente ? " · Nova revisão" : "")));
        const conferir = document.createElement("input");
        conferir.type = "checkbox";
        conferir.value = doc.id;
        conferir.dataset.tipo = doc.tipo;
        const preservado = Boolean(sessaoAtiva
            && preservarConferencias
            && preservarConferencias.tipo === tipo
            && preservarConferencias.id === id
            && preservarConferencias.revisoes.has(doc.id));
        conferir.disabled = !(jaConferida || preservado);
        conferir.checked = jaConferida || preservado;
        const abrirBtn = document.createElement("button");
        abrirBtn.type = "button";
        abrirBtn.textContent = "Visualizar " + doc.tipo;
        abrirBtn.onclick = async () => {
            fecharImagem();
            const geracaoLocal = geracaoVisor;
            const contextoEsperado = sessaoAtual?.contexto;
            controladorVisor = new AbortController();
            documentoVisor = {
                rota, docId: doc.id, tipoDoc: doc.tipo, ehPdf: false, paginaAtual: 1, totalPaginas: 1,
                conferirCheckbox: conferir, cadastroTipo: tipo, cadastroId: id, contextoEsperado
            };
            el("visor").hidden = false;
            el("visorTitulo").textContent = doc.tipo;
            el("visorEstado").textContent = "Carregando documento…";
            el("aviso").textContent = "Carregando…";
            try {
                const arquivo = await (await api(rota + "/documentos/" + doc.id,
                    {signal: controladorVisor.signal, erroVisor: true})).blob();
                if (!contextoVisorValido(geracaoLocal, contextoEsperado, tipo, id, doc.id)) return;
                if (arquivo.type === "application/pdf") {
                    documentoVisor.ehPdf = true;
                    pdfUrl = URL.createObjectURL(arquivo);
                    el("pdf").href = pdfUrl;
                    el("pdf").hidden = false;
                    const meta = await (await api(rota + "/documentos/" + doc.id + "/paginas",
                        {signal: controladorVisor.signal, erroVisor: true})).json();
                    if (!contextoVisorValido(geracaoLocal, contextoEsperado, tipo, id, doc.id)) return;
                    documentoVisor.totalPaginas = meta.totalPaginas;
                    await carregarPaginaPdf(1, geracaoLocal);
                    return;
                }
                if (arquivo.type !== "image/jpeg") throw new Error("Formato de documento inesperado.");
                const exibido = await exibirBlobImagem(arquivo, doc.tipo + " do cadastro selecionado", geracaoLocal);
                if (!exibido || !contextoVisorValido(geracaoLocal, contextoEsperado, tipo, id, doc.id)) return;
                el("visorEstado").textContent = "";
                conferir.disabled = false;
                el("aviso").textContent = "Documento aberto.";
            } catch (erro) {
                if (erro?.name === "AbortError" || !contextoVisorValido(geracaoLocal, contextoEsperado, tipo, id, doc.id)) return;
                const msg = mensagemErroVisor(erro);
                el("visorEstado").textContent = msg;
                el("aviso").textContent = msg;
            }
        };
        linha.append(abrirBtn);
        if (pendente || (tipo === "MOTORISTA" && ["CNH", "FOTO_PERFIL"].includes(doc.tipo))) {
            const label = document.createElement("label");
            label.append(conferir, " Conferi este documento");
            linha.append(label);
        }
    }
    if (!cadastro.documentos.length) item("documentos", "Nenhum documento cadastrado.");
    for (const h of historico) item("historico", [new Date(h.data).toLocaleString("pt-BR"), h.situacao, h.responsavel, h.motivo, h.codigo_publico, h.documento_publico].filter(Boolean).join(" · "));
    if (!historico.length) item("historico", "Nenhuma decisão registrada.");
    el("decisao").hidden = !pendente;
    el("resultado").hidden = false;
    el("aviso").textContent = "Consulta concluída.";
}
function mostrarOrientacao() {
    const opcao = selecionado.motivos.find(m => m.codigo === el("codigoPublico").value);
    el("mensagemPublica").textContent = opcao?.mensagem || "";
    const documentos = selecionado.documentos.filter(d => opcao?.documentos.includes(d.tipo));
    el("rotuloDocumento").hidden = !opcao?.documentos.length;
    el("docPublico").replaceChildren(new Option("Selecione o documento", ""));
    for (const doc of documentos) el("docPublico").add(new Option(doc.tipo, doc.id));
    if (documentos.length === 1) el("docPublico").value = documentos[0].id;
}
el("codigoPublico").onchange = mostrarOrientacao;
el("atualizarFila").onclick = () => {
    executar(async () => { limparDetalhe(); await fila(); el("aviso").textContent = "Fila atualizada."; });
};
el("sair").onclick = async () => {
    if (saindo || !sessaoAtiva) return;
    saindo = true;
    fecharImagem();
    main.inert = true;
    el("sair").disabled = true;
    el("aviso").textContent = "Encerrando sessão…";
    try {
        const resposta = await fetch("/api/admin/auth/logout", {
            method: "POST",
            credentials: "same-origin",
            cache: "no-store",
            signal: AbortSignal.timeout(20000),
            headers: {
                "X-XSRF-TOKEN": lerCsrf(),
                "X-FairGo-Admin-Contexto": sessaoAtual?.contexto || ""
            }
        });
        if (resposta.ok) {
            encerrarSessaoLocal(true);
            return;
        }
        if (resposta.status === 401) {
            encerrarSessaoLocal(false);
            return;
        }
        if (resposta.status === 403) {
            el("aviso").textContent = "Falha de verificação CSRF ao encerrar a sessão. Atualize a página e tente novamente.";
            return;
        }
        el("aviso").textContent = "Não foi possível encerrar a sessão no servidor. Tente novamente.";
    } catch {
        el("aviso").textContent = "Falha de comunicação ao encerrar a sessão. A sessão pode continuar ativa; tente novamente.";
    } finally {
        saindo = false;
        if (sessaoAtiva) {
            main.inert = false;
            el("sair").disabled = false;
        }
    }
};
el("fechar").onclick = fecharImagem;
el("paginaAnterior").onclick = () => {
    if (!documentoVisor || !documentoVisor.ehPdf || documentoVisor.paginaAtual <= 1) return;
    carregarPaginaPdf(documentoVisor.paginaAtual - 1, geracaoVisor);
};
el("proximaPagina").onclick = () => {
    if (!documentoVisor || !documentoVisor.ehPdf || documentoVisor.paginaAtual >= documentoVisor.totalPaginas) return;
    carregarPaginaPdf(documentoVisor.paginaAtual + 1, geracaoVisor);
};
el("zoomMenos").onclick = () => {
    if (zoomModoAjustado) {
        zoomModoAjustado = false;
        zoomIndice = 1;
    } else if (zoomIndice > 0) {
        zoomIndice--;
    }
    aplicarZoom();
};
el("zoomMais").onclick = () => {
    if (zoomModoAjustado) {
        zoomModoAjustado = false;
        zoomIndice = 3;
    } else if (zoomIndice < niveisZoom.length - 1) {
        zoomIndice++;
    }
    aplicarZoom();
};
el("zoomAjustar").onclick = () => {
    zoomModoAjustado = true;
    aplicarZoom();
};
el("busca").onsubmit = e => {
    e.preventDefault();
    if (sessaoAtiva) executar(() => consultar(el("tipo").value, el("codigo").value,
        nomes[el("tipo").value] + " · " + el("codigo").value));
};
el("conferencia").onsubmit = e => {
    e.preventDefault();
    const {tipo, id, nome, rota, versaoNome} = selecionado;
    const marcados = el("documentos").querySelectorAll("input:checked");
    const revisoes = Object.fromEntries(Array.from(marcados, c => [c.dataset.tipo, c.value]));
    if (!revisoes.CNH || !revisoes.FOTO_PERFIL) {
        el("aviso").textContent = "Abra e marque a CNH e a foto comparadas."; return;
    }
    const resultado = el("parecer").value;
    const revisoesConferidas = new Set(Array.from(marcados, c => c.value));
    if (!window.confirm("Registrar a conferência visual de " + el("titulo").textContent + "?")) return;
    executar(async () => {
        await api(rota + "/conferencias-identidade", {method: "POST", headers: {"Content-Type": "application/json"},
            body: JSON.stringify({versaoNome, revisaoCnh: revisoes.CNH, revisaoFoto: revisoes.FOTO_PERFIL, resultado})});
        await consultar(tipo, id, nome, {preservarConferencias: {tipo, id, revisoes: revisoesConferidas}});
        el("aviso").textContent = "Conferência registrada.";
    });
};
el("decisao").onsubmit = e => {
    e.preventDefault();
    const {tipo, id, nome, rota} = selecionado;
    const motivo = el("motivo").value.trim();
    const situacao = e.submitter.value;
    const documentosConferidos = Array.from(el("documentos").querySelectorAll("input:checked"), c => c.value);
    if (!motivo) { el("aviso").textContent = "Informe uma justificativa."; return; }
    const exigidos = tipo === "MOTORISTA" ? ["CNH", "ANTECEDENTES", "FOTO_PERFIL", "RESIDENCIA"] : ["CRLV"];
    const marcados = Array.from(el("documentos").querySelectorAll("input:checked"), c => c.dataset.tipo);
    const identidadeConferida = el("identidade").checked;
    if (situacao === "APROVADO" && tipo === "MOTORISTA" && !identidadeConferida) {
        el("aviso").textContent = "Confirme a conferência de identidade."; return;
    }
    if (situacao === "APROVADO" && !exigidos.every(t => marcados.includes(t))) {
        el("aviso").textContent = "Visualize e marque todos os documentos exigidos antes de aprovar."; return;
    }
    let orientacao;
    if (situacao === "REJEITADO") {
        const opcao = selecionado.motivos.find(m => m.codigo === el("codigoPublico").value);
        if (!opcao) { el("aviso").textContent = "Selecione o motivo público."; return; }
        const doc = selecionado.documentos.find(d => d.id === el("docPublico").value);
        if (opcao.documentos.length && !doc) { el("aviso").textContent = "Indique a revisão do documento."; return; }
        orientacao = {codigo: opcao.codigo, documento: doc?.tipo, revisao: doc?.id};
    }
    if (!window.confirm("Confirmar " + (situacao === "APROVADO" ? "aprovação" : "rejeição") + " de " + nome + "?\n" + motivo)) return;
    executar(async () => {
        await api(rota + "/decisoes", {method: "POST", headers: {"Content-Type": "application/json"},
            body: JSON.stringify({situacao, motivo, documentosConferidos, identidadeConferida, orientacao})});
        limparDetalhe();
        try {
            await fila();
            await consultar(tipo, id, nome);
        } catch (erro) {
            throw new Error("Decisão registrada. Atualize a consulta. " + erro.message);
        }
        el("aviso").textContent = "Decisão registrada.";
    });
};
document.addEventListener("visibilitychange", () => {
    if (!document.hidden && sessaoAtiva && !ocupado) {
        garantirContextoSessao().catch(() => {});
    }
});
window.addEventListener("focus", () => {
    if (sessaoAtiva && !ocupado) {
        garantirContextoSessao().catch(() => {});
    }
});
window.addEventListener("pagehide", () => {
    controladorSessao.abort();
    limpar();
});

(async function iniciarSessao() {
    try {
        const resposta = await fetch("/api/admin/auth/sessao", {
            credentials: "same-origin",
            cache: "no-store"
        });
        if (!resposta.ok) {
            window.location.replace("/admin/login.html");
            return;
        }
        const sessao = await resposta.json();
        sessaoAtual = sessao;
        el("adminIdentificacao").textContent = sessao.nome + " (" + sessao.identificador + ")";
        sessaoAtiva = true;
        main.hidden = false;
        await executar(async () => { await fila(); el("aviso").textContent = "Fila atualizada."; });
    } catch {
        window.location.replace("/admin/login.html");
    }
})();
