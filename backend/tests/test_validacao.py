"""Teste HTTP em um backend local iniciado com um banco exclusivo de testes."""
import base64
import datetime
import hashlib
import http.client
import http.cookiejar
import json
import os
import secrets
import subprocess
import unittest
import urllib.error
import urllib.request
import uuid
from urllib.parse import urlsplit

URL = os.environ["FAIRGO_TEST_URL"].rstrip("/")
TOKEN = secrets.token_hex(32)
DIGEST = hashlib.sha256(TOKEN.encode()).hexdigest()
JPEG = base64.b64decode("/9j/4AAQSkZJRgABAQEAYABgAAD/2wBDAAgGBgcGBQgHBwcJCQgKDBQNDAsLDBkSEw8UHRofHh0aHBwgJC4nICIsIxwcKDcpLDAxNDQ0Hyc5PTgyPC4zNDL/2wBDAQkJCQwLDBgNDRgyIRwhMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjIyMjL/wAARCAACAAIDASIAAhEBAxEB/8QAHwAAAQUBAQEBAQEAAAAAAAAAAAECAwQFBgcICQoL/8QAtRAAAgEDAwIEAwUFBAQAAAF9AQIDAAQRBRIhMUEGE1FhByJxFDKBkaEII0KxwRVS0fAkM2JyggkKFhcYGRolJicoKSo0NTY3ODk6Q0RFRkdISUpTVFVWV1hZWmNkZWZnaGlqc3R1dnd4eXqDhIWGh4iJipKTlJWWl5iZmqKjpKWmp6ipqrKztLW2t7i5usLDxMXGx8jJytLT1NXW19jZ2uHi4+Tl5ufo6erx8vP09fb3+Pn6/8QAHwEAAwEBAQEBAQEBAQAAAAAAAAECAwQFBgcICQoL/8QAtREAAgECBAQDBAcFBAQAAQJ3AAECAxEEBSExBhJBUQdhcRMiMoEIFEKRobHBCSMzUvAVYnLRChYkNOEl8RcYGRomJygpKjU2Nzg5OkNERUZHSElKU1RVVldYWVpjZGVmZ2hpanN0dXZ3eHl6goOEhYaHiImKkpOUlZaXmJmaoqOkpaanqKmqsrO0tba3uLm6wsPExcbHyMnK0tPU1dbX2Nna4uPk5ebn6Onq8vP09fb3+Pn6/9oADAMBAAIRAxEAPwD5/ooooA//2Q==")
_SESSAO_ADMIN = None


def sql(statement):
    args = [os.environ.get("PSQL", "psql"), "-XAt", "-v", "ON_ERROR_STOP=1", "-c", statement]
    return subprocess.check_output(args, text=True).strip()


def criar_conta_admin(identificador, nome, email, senha):
    admin_id = str(uuid.uuid4())
    salt = secrets.token_bytes(16)
    derivado = hashlib.pbkdf2_hmac("sha256", senha.encode("utf-8"), salt, 600000)
    senha_hash = (salt + derivado).hex()
    email_norm = email.strip().lower()
    sql(
        "INSERT INTO contas_admin (id, identificador, nome, email, senha_hash, ativo) "
        f"VALUES ('{admin_id}', '{identificador}', '{nome}', '{email_norm}', '{senha_hash}', true)"
    )
    return admin_id


def remover_conta_admin(admin_id):
    sql(f"DELETE FROM sessoes_admin WHERE admin_id='{admin_id}'")
    sql(f"DELETE FROM contas_admin WHERE id='{admin_id}'")


class SessaoAdminHttp:
    def __init__(self, email, senha):
        self.jar = http.cookiejar.CookieJar()
        self.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(self.jar))
        self.dados = None
        self.request("/api/admin/auth/sessao", 401, method="GET")
        self.dados = self.request("/api/admin/auth/login", 200, {"email": email, "senha": senha}, method="POST")

    def cookie(self, nome):
        for c in self.jar:
            if c.name == nome:
                return c.value
        return None

    def request(self, path, status, data=None, method="GET", content_type="application/json",
                extra_headers=None, incluir_csrf=True, incluir_contexto=True):
        headers = {"Content-Type": content_type, **(extra_headers or {})}
        if incluir_contexto and self.dados and path.startswith("/api/admin/") and "X-FairGo-Admin-Contexto" not in headers:
            headers["X-FairGo-Admin-Contexto"] = self.dados["contexto"]
        if incluir_csrf and method not in ("GET", "HEAD"):
            xsrf = self.cookie("XSRF-TOKEN")
            if xsrf:
                headers["X-XSRF-TOKEN"] = xsrf
        if isinstance(data, dict):
            data = json.dumps(data).encode()
        req = urllib.request.Request(URL + path, data, headers, method=method)
        try:
            resp = self.opener.open(req, timeout=45)
        except urllib.error.HTTPError as error:
            resp = error
        with resp:
            expected = status if isinstance(status, tuple) else (status,)
            assert resp.status in expected, (method, path, resp.status, status)
            body = resp.read()
            if body and resp.headers.get_content_type() == "application/json":
                return json.loads(body)
            return body


def definir_sessao_admin(sessao):
    global _SESSAO_ADMIN
    _SESSAO_ADMIN = sessao


def call(path, status, data=None, method="GET", token=TOKEN, content_type="application/json"):
    return request("/api/admin/" + path, status, data, method, token, content_type)


def request(path, status, data=None, method="GET", token=None, content_type="application/json", extra_headers=None):
    if token == TOKEN and path.startswith("/api/admin/") and _SESSAO_ADMIN is not None:
        return _SESSAO_ADMIN.request(path, status, data, method, content_type, extra_headers)
    headers = {"Content-Type": content_type, **(extra_headers or {})}
    if token:
        headers["Authorization"] = "Bearer " + token
    if isinstance(data, dict):
        data = json.dumps(data).encode()
    req = urllib.request.Request(URL + path, data, headers, method=method)
    try:
        response = urllib.request.urlopen(req, timeout=45)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        expected = status if isinstance(status, tuple) else (status,)
        assert response.status in expected, (method, path, response.status, status)
        body = response.read()
        if body and response.headers.get_content_type() == "application/json":
            return json.loads(body)
        return body


def upload(path, tipo, fields=None, image=JPEG, status=200):
    return enviar_arquivo("/api/admin/" + path + "/documentos/" + tipo, TOKEN, fields, image, status)


def enviar_arquivo(rota, token, fields=None, image=JPEG, status=200, method="PUT", headers=None):
    boundary = uuid.uuid4().hex
    chunks = []
    for key, value in (fields or {}).items():
        chunks.append(f'--{boundary}\r\nContent-Disposition: form-data; name="{key}"\r\n\r\n{value}\r\n'.encode())
    chunks.append((f'--{boundary}\r\nContent-Disposition: form-data; name="arquivo"; filename="foto.jpg"\r\n'
                   'Content-Type: image/jpeg\r\n\r\n').encode())
    chunks.extend([image, f'\r\n--{boundary}--\r\n'.encode()])
    return request(rota, status, b"".join(chunks), method, token,
                   content_type="multipart/form-data; boundary=" + boundary, extra_headers=headers)


def pdf_teste(paginas=1, catalogo=b"", texto=None):
    filhos = b" ".join(f"{i + 3} 0 R".encode() for i in range(paginas))
    objetos = [b"<< /Type /Catalog /Pages 2 0 R " + catalogo + b" >>",
               b"<< /Type /Pages /Count " + str(paginas).encode() + b" /Kids [" + filhos + b"] >>"]
    fonte, figura, conteudo = paginas + 3, paginas + 4, paginas + 5
    pagina = (f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 595 842] "
              f"/Resources << /Font << /F1 {fonte} 0 R >> /XObject << /Im {figura} 0 R >> >> "
              f"/Contents {conteudo} 0 R >>").encode()
    objetos.extend([pagina] * paginas)
    objetos.append(b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>")
    objetos.append(f"<< /Type /XObject /Subtype /Image /Width 2 /Height 2 /ColorSpace /DeviceRGB "
                   f"/BitsPerComponent 8 /Filter /DCTDecode /Length {len(JPEG)} >>\nstream\n".encode()
                   + JPEG + b"\nendstream")
    comandos = b"BT /F1 15 Tf 72 720 Td (Cadastro ficticio FairGo) Tj ET q 80 0 0 80 72 600 cm /Im Do Q"
    if texto is not None:
        comandos = texto
    objetos.append(f"<< /Length {len(comandos)} >>\nstream\n".encode() + comandos + b"\nendstream")
    dados = bytearray(b"%PDF-1.4\n")
    offsets = []
    for i, obj in enumerate(objetos, 1):
        offsets.append(len(dados))
        dados.extend(f"{i} 0 obj\n".encode() + obj + b"\nendobj\n")
    inicio = len(dados)
    dados.extend(f"xref\n0 {len(objetos)+1}\n0000000000 65535 f \n".encode())
    for offset in offsets:
        dados.extend(f"{offset:010d} 00000 n \n".encode())
    dados.extend(f"trailer\n<< /Size {len(objetos)+1} /Root 1 0 R >>\nstartxref\n{inicio}\n%%EOF\n".encode())
    return bytes(dados)


def decidir(path, ids, status, resultado="APROVADO", identidade=True):
    call(path + "/decisoes", status, {"situacao": resultado, "motivo": "Conferência manual de teste",
                                      "identidadeConferida": identidade, "documentosConferidos": ids}, "POST")


class Validacao(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not os.environ["PGDATABASE"].endswith("_test"):
            raise RuntimeError("Use um banco exclusivo com sufixo _test")
        cls.admin_email = f"teste-admin-{uuid.uuid4().hex[:8]}@fairgo.local"
        cls.admin_senha = "SenhaAdmin!123"
        cls.admin_id = criar_conta_admin("teste-admin", "Admin Teste", cls.admin_email, cls.admin_senha)
        definir_sessao_admin(SessaoAdminHttp(cls.admin_email, cls.admin_senha))
        sql("INSERT INTO limites_municipais VALUES ('0000001',8),('0000002',11) ON CONFLICT DO NOTHING")

    @classmethod
    def tearDownClass(cls):
        definir_sessao_admin(None)
        remover_conta_admin(cls.admin_id)

    def usuario(self, perfil="MOTORISTA"):
        return call("usuarios", 201, {"nome": "Pessoa Teste", "perfil": perfil,
                                      "email": uuid.uuid4().hex + "@example.com"}, "POST")["id"]

    def test_autorizacao(self):
        path = "validacao/MOTORISTA/" + str(uuid.uuid4())
        call(path, 401, token=None)
        call(path, 401, token=secrets.token_hex(32))
        # Token legado manual permanece desabilitado por padrão e não contorna a nova autenticação.
        token_legado = secrets.token_hex(32)
        digest_legado = hashlib.sha256(token_legado.encode()).hexdigest()
        sql(f"INSERT INTO credenciais_admin VALUES ('{digest_legado}','legado',now()+interval '10 minutes',false)")
        try:
            request("/api/admin/" + path, 401, token=token_legado)
            # Cabeçalhos Authorization duplicados devem ser rejeitados com 401 mesmo com token sintaticamente válido.
            import http.client
            import urllib.parse
            destino = urllib.parse.urlsplit(URL)
            conn = http.client.HTTPConnection(destino.hostname, destino.port, timeout=45)
            try:
                conn.putrequest("GET", "/api/admin/" + path)
                conn.putheader("Authorization", "Bearer " + token_legado)
                conn.putheader("Authorization", "Bearer " + token_legado)
                conn.endheaders()
                assert conn.getresponse().status == 401
            finally:
                conn.close()
        finally:
            sql(f"DELETE FROM credenciais_admin WHERE digest='{digest_legado}'")
        call(path, 404)
        passageiro = self.usuario("PASSAGEIRO")
        call("validacao/MOTORISTA/" + passageiro, 404)

    def test_credenciais_invalidas(self):
        email = f"sec-{uuid.uuid4().hex[:8]}@fairgo.local"
        senha = "SenhaSec!123"
        admin_id = criar_conta_admin("sec-" + uuid.uuid4().hex[:6], "Sec Admin", email, senha)
        self.addCleanup(remover_conta_admin, admin_id)
        sessao = SessaoAdminHttp(email, senha)
        sessao.request("/api/admin/validacao/pendentes", 200)
        digest = hashlib.sha256(sessao.cookie("FAIRGO_ADMIN_SESSAO").encode()).hexdigest()

        # Expiração e revogação invalidam a sessão.
        sql(f"UPDATE sessoes_admin SET expira_em = now() - interval '1 minute' WHERE digest='{digest}'")
        sessao.request("/api/admin/validacao/pendentes", 401)
        sessao.request("/api/admin/auth/sessao", 401)

        sessao = SessaoAdminHttp(email, senha)
        sessao.request("/api/admin/validacao/pendentes", 200)
        sql(f"DELETE FROM sessoes_admin WHERE admin_id='{admin_id}'")
        sessao.request("/api/admin/validacao/pendentes", 401)

        # Senha incorreta, conta inexistente e conta desativada retornam 401 uniforme.
        jar = http.cookiejar.CookieJar()
        opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
        opener.open(URL + "/api/admin/auth/sessao", timeout=15) if False else None
        s2 = SessaoAdminHttp(email, senha)
        s2.request("/api/admin/auth/login", 401, {"email": email, "senha": "SenhaErrada!999"}, method="POST")
        s2.request("/api/admin/auth/login", 401, {"email": "inexistente@fairgo.local", "senha": senha}, method="POST")
        sql(f"UPDATE contas_admin SET ativo=false WHERE id='{admin_id}'")
        s2.request("/api/admin/validacao/pendentes", 401)
        s2.request("/api/admin/auth/login", 401, {"email": email, "senha": senha}, method="POST")

    def test_autenticacao_csrf_isolamento_e_csp(self):
        email = f"csrf-{uuid.uuid4().hex[:8]}@fairgo.local"
        senha = "SenhaCsrf!123"
        admin_id = criar_conta_admin("csrf-" + uuid.uuid4().hex[:6], "Csrf Admin", email, senha)
        self.addCleanup(remover_conta_admin, admin_id)
        sessao = SessaoAdminHttp(email, senha)

        info = sessao.request("/api/admin/auth/sessao", 200)
        self.assertEqual(info["email"], email)
        self.assertEqual(info["nome"], "Csrf Admin")

        # CSRF bloqueia POST sem X-XSRF-TOKEN.
        sessao.request("/api/admin/usuarios", 403, {"nome": "X", "email": "x@example.com", "perfil": "PASSAGEIRO"},
                       method="POST", incluir_csrf=False)
        sessao.request("/api/admin/auth/login", 403, {"email": email, "senha": senha},
                       method="POST", incluir_csrf=False)

        # Isolamento: cookie Admin não acessa Driver.
        sessao.request("/api/driver/me", 401)

        # Logout revoga sessão e impede reuso do cookie antigo.
        cookie_antigo = sessao.cookie("FAIRGO_ADMIN_SESSAO")
        sessao.request("/api/admin/auth/logout", 204, method="POST")
        sessao.request("/api/admin/auth/sessao", 401)
        req_reuso = urllib.request.Request(
            URL + "/api/admin/validacao/pendentes",
            headers={"Cookie": f"FAIRGO_ADMIN_SESSAO={cookie_antigo}"}
        )
        with self.assertRaises(urllib.error.HTTPError) as err:
            urllib.request.urlopen(req_reuso, timeout=15)
        self.assertEqual(err.exception.code, 401)

        # Headers de segurança e CSP nas páginas Admin.
        for pagina in ("/admin/login.html", "/admin/index.html"):
            with urllib.request.urlopen(URL + pagina, timeout=15) as resp:
                self.assertEqual(resp.status, 200)
                csp = resp.headers.get("Content-Security-Policy", "")
                self.assertIn("default-src 'none'", csp)
                self.assertIn("script-src 'self'", csp)
                self.assertIn("style-src 'self'", csp)
                self.assertIn("img-src 'self' blob:", csp)
                self.assertIn("frame-ancestors 'none'", csp)
                self.assertEqual(resp.headers.get("Referrer-Policy"), "no-referrer")
                self.assertEqual(resp.headers.get("X-Frame-Options"), "DENY")
                self.assertEqual(resp.headers.get("X-Content-Type-Options"), "nosniff")

    def test_motorista(self):
        path = "validacao/MOTORISTA/" + self.usuario()
        decidir(path, [], 422)
        upload(path, "CNH", status=400)
        upload(path, "ANTECEDENTES", image=b"conteudo invalido", status=400)
        upload(path, "FOTO_PERFIL", image=pdf_teste(), status=400)
        upload(path, "RESIDENCIA", image=b"%PDF-invalido", status=400)
        upload(path, "CNH", {"ear": "true", "validade": "2099-01-01"}, image=pdf_teste(11), status=400)
        marcado = pdf_teste(catalogo=b"/OpenAction << /S /JavaScript /JS () >>")
        doc = upload(path, "CNH", {"ear": "true", "validade": "2099-01-01"}, image=marcado)
        copia = call(path + "/documentos/" + doc["id"], 200)
        self.assertTrue(copia.startswith(b"%PDF-"))
        self.assertNotEqual(copia, marcado)
        self.assertNotIn(b"/JavaScript", copia)
        self.assertEqual(call(path + "/documentos/" + doc["id"] + "/paginas", 200), {"totalPaginas": 1})
        self.assertTrue(call(path + "/documentos/" + doc["id"] + "/paginas/1", 200).startswith(b"\xff\xd8"))
        call(path + "/documentos/" + doc["id"] + "/paginas/0", 400)
        call(path + "/documentos/" + doc["id"] + "/paginas/2", 422)
        call(path + "/documentos/" + doc["id"] + "/paginas", 401, token=None)
        call(path + "/documentos/" + doc["id"] + "/paginas/1", 401, token=None)
        ids = [upload(path, "FOTO_PERFIL")["id"]]
        call(path + "/documentos/" + ids[0] + "/paginas", 400)
        for tipo in ("ANTECEDENTES", "RESIDENCIA"):
            revisao = upload(path, tipo, image=pdf_teste(3 if tipo == "RESIDENCIA" else 1))["id"]
            self.assertTrue(call(path + "/documentos/" + revisao, 200).startswith(b"%PDF-"))
            if tipo == "RESIDENCIA":
                self.assertEqual(call(path + "/documentos/" + revisao + "/paginas", 200), {"totalPaginas": 3})
                self.assertTrue(call(path + "/documentos/" + revisao + "/paginas/3", 200).startswith(b"\xff\xd8"))
            ids.append(revisao)
        for ear, validade in [("false", "2099-01-01"), ("true", "2000-01-01")]:
            cnh = upload(path, "CNH", {"ear": ear, "validade": validade})["id"]
            decidir(path, ids + [cnh], 422)
        decidir(path, [], 201, "REJEITADO")
        cnh = upload(path, "CNH", {"ear": "true", "validade": "2099-01-01"})["id"]
        self.assertTrue(call(path + "/documentos/" + cnh, 200).startswith(b"\xff\xd8"))
        self.assertFalse(sql(f"SELECT encode(imagem_cifrada,'hex') FROM documentos_cadastro WHERE id='{cnh}'").startswith("ffd8"))
        decidir(path, ids + [str(uuid.uuid4())], 422)
        decidir(path, ids + [cnh], 422, identidade=False)
        decidir(path, [ids[0], ids[2], cnh], 422)
        decidir(path, ids + [cnh], 201)
        decidir(path, ids + [cnh], 409)
        history = call(path + "/historico", 200)
        self.assertEqual([h["situacao"] for h in history], ["REJEITADO", "PENDENTE", "APROVADO"])
        self.assertTrue(all(h["responsavel"] == "teste-admin" and h["data"] and h["motivo"] for h in history))
        self.assertCountEqual(history[-1]["revisoes_conferidas"], ids + [cnh])
        self.assertEqual(call(path, 200)["situacao"], "APROVADO")
        tox = upload(path, "TOXICOLOGICO", {"validade": "2000-01-01"})
        decidir(path, ids + [cnh, tox["id"]], 201)

    def test_veiculo(self):
        placa = "TST" + str(secrets.randbelow(10000)).zfill(4)
        payload = {"placa": placa, "motoristaId": self.usuario()}
        id_veiculo = call("veiculos", 201, payload, "POST")["id"]
        call("veiculos", 409, payload, "POST")
        path = "validacao/VEICULO/" + id_veiculo
        ids = [upload(path, "CRLV", image=pdf_teste(10))["id"]]
        decidir(path, ids, 422)
        ano = int(sql("SELECT extract(year FROM now() AT TIME ZONE 'America/Sao_Paulo')"))
        for portas, ar, idade, cidade, status in [
            (3, True, 1, "0000002", 422), (4, False, 1, "0000002", 422), (4, True, 1, "0000000", 422),
            (4, True, 9, "0000001", 422), (4, True, 12, "0000002", 422), (4, True, 11, "0000002", 201),
            (4, True, 8, "0000001", 201)
        ]:
            call(path + "/dados", 204, {"portas": portas, "arCondicionado": ar, "anoFabricacao": ano - idade,
                                        "municipio": cidade}, "PUT")
            decidir(path, ids, status)
            if status == 201:
                self.assertEqual(call(path + "/historico", 200)[-1]["revisoes_conferidas"], ids)

    def test_contencao_origem_admin(self):
        destino = urlsplit(URL)
        origem = "127.0.0.4"
        chave = hashlib.sha256(("admin-origem:" + origem).encode()).hexdigest()
        sql(f"DELETE FROM limites_driver WHERE chave='{chave}'")
        self.addCleanup(sql, f"DELETE FROM limites_driver WHERE chave='{chave}'")
        cookie_valido = _SESSAO_ADMIN.cookie("FAIRGO_ADMIN_SESSAO")

        def chamar(rota, cookie=None, extra=None):
            conn = http.client.HTTPConnection(destino.hostname, destino.port, timeout=15,
                                              source_address=(origem, 0))
            headers = dict(extra or {})
            if cookie is not None:
                headers["Cookie"] = f"FAIRGO_ADMIN_SESSAO={cookie}"
            try:
                conn.request("GET", rota, headers=headers)
                resp = conn.getresponse()
                resp.read()
                return resp.status
            finally:
                conn.close()

        # Requisições válidas devolvem a reserva e não esgotam a cota.
        for _ in range(22):
            self.assertEqual(chamar("/api/admin/validacao/pendentes", cookie_valido), 200)

        # 20 tentativas inválidas (ausente, malformado, inexistente) retornam 401 uniforme; 21ª retorna 429.
        invalidos = [None, "malformado", "adm_" + secrets.token_hex(32)]
        for i in range(20):
            self.assertEqual(chamar("/api/admin/validacao/pendentes", invalidos[i % 3]), 401)
        self.assertEqual(chamar("/api/admin/validacao/pendentes", cookie_valido), 429)
        self.assertEqual(chamar("/api/admin/validacao/pendentes", "adm_" + secrets.token_hex(32),
                                {"Forwarded": "for=192.0.2.50", "X-Forwarded-For": "192.0.2.50"}), 429)
        # Arquivos públicos do painel e rotas Driver não são afetados.
        self.assertEqual(chamar("/admin/index.html"), 200)
        self.assertEqual(chamar("/admin/login.html"), 200)
        self.assertEqual(chamar("/admin/painel.js"), 200)
        self.assertEqual(chamar("/admin/login.js"), 200)
        self.assertEqual(chamar("/admin/painel.css"), 200)
        self.assertEqual(chamar("/api/driver/me"), 401)
        # Expiração da janela libera novamente a origem.
        sql(f"UPDATE limites_driver SET ate=now() WHERE chave='{chave}'")
        self.assertEqual(chamar("/api/admin/validacao/pendentes", cookie_valido), 200)

    def test_cli_real_e_protecao_producao(self):
        import glob
        jars = [j for j in glob.glob("target/backend-*.jar") + glob.glob("backend/target/backend-*.jar")
                if not j.endswith(".original")]
        if not jars:
            self.skipTest("JAR empacotado não encontrado para ensaio CLI")
        jar = jars[0]
        suf = uuid.uuid4().hex[:8]
        ident = "cli-" + suf
        email = f"cli-{suf}@fairgo.local"
        senha1 = "SenhaCliInicial!123"
        senha2 = "SenhaCliNova!456"

        def rodar_cli(acao, senha=None, extra=None):
            env = dict(os.environ)
            if senha is not None:
                env["FAIRGO_ADMIN_SENHA"] = senha
            cmd = ["java", "-jar", jar, "--spring.main.web-application-type=none", f"--fairgo.admin.cli={acao}",
                   f"--admin.email={email}", *(extra or [])]
            return subprocess.run(cmd, env=env, capture_output=True, text=True, timeout=60)

        self.addCleanup(lambda: sql(f"DELETE FROM contas_admin WHERE email='{email}'"))
        r_criar = rodar_cli("criar", senha1, [f"--admin.identificador={ident}", "--admin.nome=Admin CLI"])
        self.assertEqual(r_criar.returncode, 0, r_criar.stderr + r_criar.stdout)

        sessao = SessaoAdminHttp(email, senha1)
        sessao.request("/api/admin/validacao/pendentes", 200)

        r_redef = rodar_cli("redefinir-senha", senha2)
        self.assertEqual(r_redef.returncode, 0, r_redef.stderr + r_redef.stdout)
        sessao.request("/api/admin/validacao/pendentes", 401)
        SessaoAdminHttp(email, senha2).request("/api/admin/validacao/pendentes", 200)

        self.assertEqual(rodar_cli("desativar").returncode, 0)
        SessaoAdminHttp(email, senha2) if False else None
        s_inativa = SessaoAdminHttp.__new__(SessaoAdminHttp)
        s_inativa.dados = None
        s_inativa.jar = http.cookiejar.CookieJar()
        s_inativa.opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(s_inativa.jar))
        s_inativa.request("/api/admin/auth/sessao", 401, method="GET")
        s_inativa.request("/api/admin/auth/login", 401, {"email": email, "senha": senha2}, method="POST")

        self.assertEqual(rodar_cli("ativar").returncode, 0)
        SessaoAdminHttp(email, senha2).request("/api/admin/validacao/pendentes", 200)

        # Em produção, habilitar token legado deve falhar na inicialização.
        r_prod = subprocess.run(
            ["java", "-jar", jar, "--fairgo.producao=true", "--fairgo.admin.token-legado.habilitado=true",
             "--server.port=0"],
            capture_output=True, text=True, timeout=45
        )
        self.assertNotEqual(r_prod.returncode, 0)

    def test_contexto_sessao_atomico_e_protecao_logout(self):
        email_a = f"ctx-a-{uuid.uuid4().hex[:8]}@fairgo.local"
        email_b = f"ctx-b-{uuid.uuid4().hex[:8]}@fairgo.local"
        id_a = criar_conta_admin("ctx-a-" + uuid.uuid4().hex[:6], "Admin Ctx A", email_a, "SenhaCtxA!123")
        id_b = criar_conta_admin("ctx-b-" + uuid.uuid4().hex[:6], "Admin Ctx B", email_b, "SenhaCtxB!123")
        self.addCleanup(remover_conta_admin, id_a)
        self.addCleanup(remover_conta_admin, id_b)

        sessao_a = SessaoAdminHttp(email_a, "SenhaCtxA!123")
        sessao_b = SessaoAdminHttp(email_b, "SenhaCtxB!123")
        ctx_a = sessao_a.dados["contexto"]
        self.assertNotEqual(ctx_a, sessao_b.dados["contexto"])

        # Simula aba desatualizada: cookie de B com contexto esperado de A entre verificação e operação.
        email_alvo = f"alvo-{uuid.uuid4().hex[:8]}@example.com"
        sessao_b.request("/api/admin/usuarios", 401,
                         {"nome": "Bloqueado", "email": email_alvo, "perfil": "PASSAGEIRO"},
                         method="POST", extra_headers={"X-FairGo-Admin-Contexto": ctx_a})
        self.assertEqual(sql(f"SELECT count(*) FROM usuarios WHERE email='{email_alvo}'"), "0")
        sessao_b.request("/api/admin/validacao/pendentes", 401,
                         extra_headers={"X-FairGo-Admin-Contexto": ctx_a})

        # Logout com contexto desatualizado é rejeitado e NÃO revoga a sessão B.
        sessao_b.request("/api/admin/auth/logout", 401, method="POST",
                         extra_headers={"X-FairGo-Admin-Contexto": ctx_a})
        self.assertEqual(sessao_b.request("/api/admin/auth/sessao", 200)["identificador"],
                         sessao_b.dados["identificador"])

        # Operação mutável sem cabeçalho de contexto também é rejeitada.
        sessao_b.request("/api/admin/usuarios", 401,
                         {"nome": "Sem Contexto", "email": email_alvo, "perfil": "PASSAGEIRO"},
                         method="POST", incluir_contexto=False)
        sessao_b.request("/api/admin/auth/logout", 401, method="POST", incluir_contexto=False)

        # Com o contexto correto de B, a operação é concluída normalmente.
        sessao_b.request("/api/admin/usuarios", 201,
                         {"nome": "Permitido", "email": email_alvo, "perfil": "PASSAGEIRO"},
                         method="POST")
        sessao_b.request("/api/admin/auth/logout", 204, method="POST")


if __name__ == "__main__":
    unittest.main(verbosity=2)
