"""SEC-002.0: HTTP real, PostgreSQL descartável e duas inicializações do JAR."""
import base64
import secrets
import concurrent.futures
import hashlib
import json
import os
import pathlib
import subprocess
import threading
import time
import unittest
import urllib.error
import urllib.request
from contextlib import contextmanager

from test_driver import cadastro
from test_validacao import sql

BASE = "http://127.0.0.1:18085"

def http(method, path, data=None, authorization=None, rotate=False):
    headers = {"Content-Type": "application/json"}
    if authorization:
        headers["Authorization"] = authorization
    if rotate:
        headers["FairGo-Sessao"] = "rotativa"
    request = urllib.request.Request(BASE + "/api/driver/" + path,
            json.dumps(data).encode() if data is not None else None, headers, method=method)
    try:
        response = urllib.request.urlopen(request, timeout=15)
    except urllib.error.HTTPError as error:
        response = error
    with response:
        body = response.read()
        return response.status, json.loads(body) if body else {}

@contextmanager
def server(env, *extra_args):
    jar, = pathlib.Path("target").glob("backend-*.jar")
    args = ["java", "-jar", str(jar), "--server.address=127.0.0.1", "--server.port=18085",
            *(extra_args or ("--fairgo.sessao.acesso-segundos=900", "--fairgo.sessao.renovacao-dias=30"))]
    with subprocess.Popen(args, env=env) as proc:
        try:
            for _ in range(90):
                if proc.poll() is not None:
                    raise RuntimeError("Falha na inicialização do JAR")
                try:
                    if http("GET", "me")[0] == 401:
                        break
                except urllib.error.URLError:
                    pass
                time.sleep(0.5)
            else:
                raise RuntimeError("Servidor indisponível")
            yield
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=15)
            except subprocess.TimeoutExpired:
                proc.kill()

class Persistencia(unittest.TestCase):
    def test_ciclo(self):
        self.assertTrue(os.environ["PGDATABASE"].endswith("_test"))
        env = dict(os.environ, FAIRGO_DOCUMENT_KEY=base64.b64encode(secrets.token_bytes(32)).decode())
        sql("DELETE FROM limites_driver")
        def login(user, persistent=True):
            status, pair = http("POST", "sessoes", {"identificador":user["email"], "senha":user["senha"]}, rotate=persistent)
            self.assertEqual(status, 200)
            return pair
        def refresh(pair):
            return http("POST", "sessoes/renovacao", authorization="Refresh " + pair["renovacao"])
        def me(pair):
            return http("GET", "me", authorization="Bearer " + pair["token"])[0]
        with server(env):
            a,b = cadastro(),cadastro()
            for u in (a,b):
                self.assertEqual(http("POST","contas",u)[0],201)
            legacy = login(a,False)
            self.assertEqual(set(legacy), {"token","expiraEm"})
            first, other = login(a), login(b)
            self.assertEqual(me(first),200)
        with server(env):
            self.assertEqual(me(first),200)
            digest = hashlib.sha256(first["token"].encode()).hexdigest()
            sql(f"UPDATE renovacoes_driver SET acesso_ate=now() WHERE acesso='{digest}'")
            self.assertEqual(me(first),401)
            status, pair = refresh(first)
            self.assertEqual(status,200)
            self.assertEqual(me(pair),200)
            self.assertEqual(refresh(first)[0],401)
            self.assertEqual(me(pair),401)
            self.assertEqual(me(other),200)
            self.assertEqual(me(legacy),200)
            pair = login(a)
            barrier = threading.Barrier(2)
            def race():
                barrier.wait(timeout=10)
                return refresh(pair)
            with concurrent.futures.ThreadPoolExecutor(2) as pool:
                futures = [pool.submit(race) for _ in range(2)]
                results = [f.result(timeout=20) for f in futures]
            self.assertEqual(sorted(r[0] for r in results),[200,401])
            winner = next(r[1] for r in results if r[0]==200)
            self.assertEqual(me(winner),401)
            sessions = [login(a) for _ in range(3)]
            self.assertEqual(me(legacy),401)
            status,new = refresh(sessions[0])
            self.assertEqual(status,200)
            self.assertTrue(all(me(s)==200 for s in sessions[1:]))
            self.assertEqual(http("DELETE","sessoes/atual",authorization="Bearer "+new["token"])[0],204)
            self.assertEqual(refresh(new)[0],401)
            self.assertEqual(me(other),200)
            # Cabeçalho inválido não faz fallback silencioso para legado.
            req_invalido = urllib.request.Request(BASE + "/api/driver/sessoes",
                    json.dumps({"identificador": a["email"], "senha": a["senha"]}).encode(),
                    {"Content-Type": "application/json", "FairGo-Sessao": "invalido"}, method="POST")
            with self.assertRaises(urllib.error.HTTPError) as erro:
                urllib.request.urlopen(req_invalido, timeout=15)
            self.assertEqual(erro.exception.code, 400)
        with server(env, "--fairgo.sessao.acesso-segundos=0", "--fairgo.sessao.renovacao-dias=0"):
            status_503, _ = http("POST", "sessoes", {"identificador": a["email"], "senha": a["senha"]}, rotate=True)
            self.assertEqual(status_503, 503)
            self.assertEqual(refresh(new)[0], 503)
        # Isolamento entre credenciais Driver e Admin + saturação 429 + cabeçalho inválido 401.
        sql("DELETE FROM limites_driver")
        admin_token = secrets.token_hex(32)
        admin_digest = hashlib.sha256(admin_token.encode()).hexdigest()
        sql(f"INSERT INTO credenciais_admin VALUES ('{admin_digest}','adm-persist',now()+interval '1 hour',false)")
        try:
            with server(env, "--fairgo.sessao.acesso-segundos=900", "--fairgo.sessao.renovacao-dias=30",
                        "--fairgo.sessao.renovacao.origem=2", "--fairgo.sessao.renovacao.global=100"):
                par_iso = login(b)
                self.assertEqual(http("GET", "me", authorization="Bearer " + admin_token)[0], 401)
                req_adm = urllib.request.Request(BASE + "/api/admin/validacao/pendentes",
                        headers={"Authorization": "Bearer " + par_iso["token"]})
                with self.assertRaises(urllib.error.HTTPError) as e_adm:
                    urllib.request.urlopen(req_adm, timeout=15)
                self.assertEqual(e_adm.exception.code, 401)
                for _ in range(2):
                    self.assertEqual(http("POST", "sessoes/renovacao", authorization="Refresh invalido")[0], 401)
                self.assertEqual(http("POST", "sessoes/renovacao", authorization="Refresh " + par_iso["renovacao"])[0], 429)
        finally:
            sql(f"DELETE FROM credenciais_admin WHERE digest='{admin_digest}'")

if __name__ == "__main__":
    unittest.main()
