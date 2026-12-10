const el = id => document.getElementById(id);
const canalSessao = typeof BroadcastChannel === "function" ? new BroadcastChannel("fairgo_admin_sessao") : null;
let enviando = false;

function lerCsrf() {
    for (const parte of document.cookie.split(";")) {
        const [nome, ...resto] = parte.trim().split("=");
        if (nome === "XSRF-TOKEN") return decodeURIComponent(resto.join("="));
    }
    return "";
}

async function verificarSessao() {
    try {
        const resposta = await fetch("/api/admin/auth/sessao", {
            credentials: "same-origin",
            cache: "no-store"
        });
        if (resposta.ok) {
            window.location.replace("/admin/index.html");
        }
    } catch {
        // Permanece na tela de login se offline.
    }
}

el("alternarSenha").onclick = () => {
    const campo = el("senha");
    const mostrar = campo.type === "password";
    campo.type = mostrar ? "text" : "password";
    el("alternarSenha").textContent = mostrar ? "Ocultar" : "Mostrar";
    el("alternarSenha").setAttribute("aria-pressed", String(mostrar));
};

function ocultarSenha() {
    el("senha").type = "password";
    el("alternarSenha").textContent = "Mostrar";
    el("alternarSenha").setAttribute("aria-pressed", "false");
}

el("login").onsubmit = async e => {
    e.preventDefault();
    if (enviando) return;
    ocultarSenha();
    enviando = true;
    el("erro").textContent = "";
    el("entrar").disabled = true;
    el("entrar").textContent = "Entrando…";
    try {
        if (!lerCsrf()) {
            await fetch("/api/admin/auth/sessao", {credentials: "same-origin", cache: "no-store"});
        }
        const resposta = await fetch("/api/admin/auth/login", {
            method: "POST",
            credentials: "same-origin",
            cache: "no-store",
            signal: AbortSignal.timeout(20000),
            headers: {
                "Content-Type": "application/json",
                "X-XSRF-TOKEN": lerCsrf()
            },
            body: JSON.stringify({
                email: el("email").value.trim(),
                senha: el("senha").value
            })
        });
        if (resposta.ok) {
            const sessao = await resposta.json();
            el("senha").value = "";
            if (canalSessao) {
                canalSessao.postMessage({tipo: "login", identificador: sessao.identificador, contexto: sessao.contexto});
            }
            window.location.replace("/admin/index.html");
            return;
        }
        if (resposta.status === 429) {
            el("erro").textContent = "Muitas tentativas. Aguarde antes de tentar novamente.";
        } else if (resposta.status === 401 || resposta.status === 400) {
            el("erro").textContent = "E-mail ou senha inválidos.";
        } else {
            el("erro").textContent = "Não foi possível entrar. Tente novamente.";
        }
    } catch {
        el("erro").textContent = "Falha de comunicação. Tente novamente.";
    } finally {
        enviando = false;
        el("entrar").disabled = false;
        el("entrar").textContent = "Entrar";
    }
};

window.addEventListener("pagehide", () => {
    ocultarSenha();
    el("senha").value = "";
});

verificarSessao();
