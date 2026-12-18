"""Integração entre as duas APIs com evidências fictícias."""
import datetime
import json
import os
import secrets
import subprocess
import time
import string
import unittest
import urllib.error
import urllib.request
import uuid
from concurrent.futures import ThreadPoolExecutor
from threading import Barrier
from uuid import UUID

from test_driver import cadastro
from test_validacao import (TOKEN, URL, SessaoAdminHttp, call, criar_conta_admin, decidir,
                            definir_sessao_admin, enviar_arquivo, pdf_teste, remover_conta_admin,
                            request, sql)


class DocumentosDriver(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        if not os.environ["PGDATABASE"].endswith("_test"):
            raise RuntimeError("Use banco exclusivo com sufixo _test")
        sql("DELETE FROM limites_driver")
        cls.admin_email = f"integracao-{uuid.uuid4().hex[:8]}@fairgo.local"
        cls.admin_senha = "SenhaIntegracao!123"
        cls.admin_id = criar_conta_admin("admin-integracao", "Admin Integracao", cls.admin_email, cls.admin_senha)
        definir_sessao_admin(SessaoAdminHttp(cls.admin_email, cls.admin_senha))
        sql("INSERT INTO limites_municipais VALUES ('0000002',11) ON CONFLICT DO NOTHING")

    @classmethod
    def tearDownClass(cls):
        definir_sessao_admin(None)
        remover_conta_admin(cls.admin_id)

    def motorista(self):
        dados = cadastro()
        id_ = request("/api/driver/contas", 201, dados, "POST")["id"]
        token = request("/api/driver/sessoes", 200, {"identificador":id_, "senha":dados["senha"]}, "POST")["token"]
        return id_, token

    def placa(self):
        return "".join(secrets.choice(string.ascii_uppercase) for _ in range(3)) + str(secrets.randbelow(10000)).zfill(4)

    def documentos_obrigatorios(self, token):
        rota = "/api/driver/me/documentos/"
        cnh = enviar_arquivo(rota + "CNH", token, {"ear": "true", "validade": "2099-01-01"})["id"]
        return [cnh] + [enviar_arquivo(rota + tipo, token)["id"]
                        for tipo in ("ANTECEDENTES", "FOTO_PERFIL", "RESIDENCIA")]

    def cabecalho_assistido(self, rota, token):
        req = urllib.request.Request(URL + rota, headers={"Authorization": "Bearer " + token})
        with urllib.request.urlopen(req, timeout=15) as resp:
            self.assertEqual(resp.status, 200)
            return resp.headers.get("X-FairGo-Crlv-Assistido")

    def enviar_status(self, rota, token, image, headers):
        boundary = uuid.uuid4().hex
        corpo = (f'--{boundary}\r\nContent-Disposition: form-data; name="arquivo"; filename="crlv.pdf"\r\n'
                 'Content-Type: application/pdf\r\n\r\n').encode() + image + f'\r\n--{boundary}--\r\n'.encode()
        req = urllib.request.Request(URL + rota, corpo, {
            "Content-Type": "multipart/form-data; boundary=" + boundary,
            "Authorization": "Bearer " + token,
            **headers,
        }, method="PUT")
        try:
            resp = urllib.request.urlopen(req, timeout=45)
        except urllib.error.HTTPError as erro:
            resp = erro
        with resp:
            dados = resp.read()
            return resp.status, (json.loads(dados) if dados and resp.headers.get_content_type() == "application/json" else None)

    @unittest.skipIf(os.getenv("FAIRGO_CRLV_HOMOLOGACAO") == "true", "homologação ativada")
    def test_crlv_desativado_por_padrao(self):
        _, token = self.motorista()
        rota = "/api/driver/veiculos"
        self.assertEqual(self.cabecalho_assistido(rota, token), "false")
        pdf = pdf_teste(texto=b"BT /F1 12 Tf 60 700 Td (CRLV-E) Tj 0 -20 Td (PLACA: ABC1234) Tj ET")
        enviar_arquivo(rota + "/crlv/analise", token, image=pdf, method="POST", status=404)
        id_ = request(rota, 201, {"placa": self.placa()}, "POST", token)["id"]
        alvo = rota + "/" + id_
        self.assertEqual(self.cabecalho_assistido(alvo, token), "false")
        dados = {"portas": 4, "arCondicionado": True, "anoFabricacao": 2020, "municipio": "0000002"}
        request(alvo + "/dados", 204, dados, "PUT", token)
        manual = enviar_arquivo(alvo + "/crlv", token, image=pdf)["id"]
        self.assertEqual(request(alvo, 200, token=token)["revisaoCrlv"], manual)
        enviar_arquivo(alvo + "/crlv", token, image=pdf, status=404,
                       headers={"X-FairGo-Analise": "qualquer", "X-FairGo-Revisao": manual})
        self.assertEqual(request(alvo, 200, token=token)["revisaoCrlv"], manual)

    @unittest.skipUnless(os.getenv("FAIRGO_CRLV_HOMOLOGACAO")=="true","homologação desativada")
    def test_crlv_assistido(self):
        conta_dados = cadastro()
        titular = request("/api/driver/contas", 201, conta_dados, "POST")["id"]
        token = request("/api/driver/sessoes", 200, {"identificador": titular, "senha": conta_dados["senha"]}, "POST")["token"]
        sessao_revogada = request("/api/driver/sessoes", 200, {"identificador": titular, "senha": conta_dados["senha"]}, "POST")["token"]
        _, outro = self.motorista()
        _, terceiro = self.motorista()
        placa = self.placa()
        pdf = pdf_teste(texto=f"BT /F1 12 Tf 60 700 Td (CRLV-E) Tj 0 -20 Td (PLACA: {placa}) Tj 0 -20 Td (ANO FABRICACAO: 2020) Tj 0 -20 Td (NOME: PRIVADO) Tj ET".encode())
        sem_ano = pdf_teste(texto=f"BT /F1 12 Tf 60 700 Td (CRLV-E) Tj 0 -20 Td (PLACA: {placa}) Tj ET".encode())
        rota = "/api/driver/veiculos"
        self.assertEqual(self.cabecalho_assistido(rota, token), "true")
        def analisar(status, valor=pdf, sessao=token):
            return enviar_arquivo(rota+"/crlv/analise",sessao,image=valor,method="POST",status=status)
        analisar(401,sessao=None)
        previa = analisar(200)
        prova_revogada = analisar(200, sessao=sessao_revogada)["prova"]
        prova_outro = analisar(200, sessao=outro)["prova"]
        self.assertEqual(previa["placa"]["texto"],placa)
        self.assertEqual(previa["fabricacao"]["numero"],2020)
        self.assertFalse(previa["autenticidadeVerificada"])
        self.assertNotIn("PRIVADO",str(previa))
        self.assertEqual(request(rota,200,token=token),[])
        id_ = request(rota,201,{"placa":placa},"POST",token)["id"]
        alvo=rota+"/"+id_
        self.assertEqual(self.cabecalho_assistido(alvo, token), "true")
        def confirmar(status, arquivo=pdf, revisao="ausente", sessao=token, prova=None):
            return enviar_arquivo(alvo+"/crlv",sessao,image=arquivo,status=status,
                headers={"X-FairGo-Analise":prova or previa["prova"],"X-FairGo-Revisao":revisao})
        # Formulário técnico ainda não salvo no servidor (mesmo sem ano extraído no PDF): 409.
        confirmar(409, arquivo=sem_ano, prova=analisar(200, valor=sem_ano)["prova"])
        # Titularidade conferida antes da prova e da reextração: terceiro sempre recebe 404 sem vazar estado.
        confirmar(404, sessao=outro, prova=previa["prova"])
        confirmar(404, sessao=outro, prova=prova_outro)
        confirmar(404, arquivo=b"invalido", sessao=outro, prova="invalida")
        # Revogação de sessão impede análise e confirmação subsequentes com 401.
        request("/api/driver/sessoes/atual", 204, method="DELETE", token=sessao_revogada)
        analisar(401, sessao=sessao_revogada)
        confirmar(401, sessao=sessao_revogada, prova=prova_revogada)
        confirmar(409,arquivo=pdf+b" ")
        divergente = pdf.replace(placa.encode(), ("ZZZ9999" if placa!="ZZZ9999" else "ZZZ9998").encode())
        confirmar(409,arquivo=divergente,prova=analisar(200,valor=divergente)["prova"])
        dados={"portas":4,"arCondicionado":True,"anoFabricacao":2021,"municipio":"0000002"}
        request(alvo+"/dados",204,dados,"PUT",token)
        confirmar(409)
        self.assertIsNone(request(alvo,200,token=token)["revisaoCrlv"])
        request(alvo+"/dados",204,dict(dados,anoFabricacao=2020),"PUT",token)
        # Prova HMAC emitida para outro titular rejeitada com 409 mesmo no veículo do próprio titular.
        confirmar(409, sessao=token, prova=prova_outro)
        self.assertIsNone(request(alvo,200,token=token)["revisaoCrlv"])
        # Segundo titular para validar concorrência e revisão obsoleta dentro da cota de 12 operações.
        _, titular2 = self.motorista()
        placa2 = self.placa()
        pdf2 = pdf_teste(texto=f"BT /F1 12 Tf 60 700 Td (CRLV-E) Tj 0 -20 Td (PLACA: {placa2}) Tj 0 -20 Td (ANO FABRICACAO: 2020) Tj ET".encode())
        previa2 = enviar_arquivo(rota + "/crlv/analise", titular2, image=pdf2, method="POST", status=200)
        id2 = request(rota, 201, {"placa": placa2}, "POST", titular2)["id"]
        alvo2 = rota + "/" + id2
        request(alvo2 + "/dados", 204, dict(dados, anoFabricacao=2020), "PUT", titular2)
        def confirmar2(status, arquivo=pdf2, revisao="ausente"):
            return enviar_arquivo(alvo2 + "/crlv", titular2, image=arquivo, status=status,
                headers={"X-FairGo-Analise": previa2["prova"], "X-FairGo-Revisao": revisao})
        # Confirmações concorrentes: apenas uma grava (200) e a outra recebe conflito (409) sob FOR UPDATE.
        inicio = Barrier(2, timeout=15)
        cabecalhos = {"X-FairGo-Analise": previa2["prova"], "X-FairGo-Revisao": "ausente"}
        def concorrer():
            inicio.wait()
            return self.enviar_status(alvo2 + "/crlv", titular2, pdf2, cabecalhos)
        with ThreadPoolExecutor(max_workers=2) as pool:
            resultados = [f.result() for f in [pool.submit(concorrer), pool.submit(concorrer)]]
        self.assertEqual(sorted( codigo for codigo, _ in resultados ), [200, 409])
        revisao = next(corpo["id"] for codigo, corpo in resultados if codigo == 200)
        self.assertEqual(request(alvo2,200,token=titular2)["revisaoCrlv"],revisao)
        # Revisão documental obsoleta (ausente ou substituída pelo fluxo manual legado): 409.
        confirmar2(409, revisao="ausente")
        revisao_manual = enviar_arquivo(alvo2 + "/crlv", titular2, image=pdf_teste())["id"]
        self.assertNotEqual(revisao_manual, revisao)
        confirmar2(409, revisao=revisao)
        self.assertEqual(request(alvo2,200,token=titular2)["revisaoCrlv"], revisao_manual)
        nova = confirmar2(200, revisao=revisao_manual)["id"]
        self.assertNotEqual(nova, revisao_manual)
        self.assertEqual(request(alvo2,200,token=titular2)["revisaoCrlv"], nova)
        # Conta independente: esgotar o orçamento de 12 operações sem executar o extrator.
        for _ in range(12): analisar(400,valor=b"invalid",sessao=terceiro)
        analisar(429,valor=b"invalid",sessao=terceiro)

    def test_orientacao_publica(self):
        titular, token = self.motorista()
        _, outro = self.motorista()
        alvo = "validacao/MOTORISTA/" + titular
        rota = "/api/driver/me/situacao"
        foto = enviar_arquivo("/api/driver/me/documentos/FOTO_PERFIL", token)["id"]
        alheia = enviar_arquivo("/api/driver/me/documentos/FOTO_PERFIL", outro)["id"]
        motivo = {"codigo": "FOTO_INADEQUADA", "documento": "FOTO_PERFIL", "revisao": foto}
        decisao = {"situacao": "REJEITADO", "motivo": "anotacao-interna-22", "orientacao": motivo}
        def decidir_com(status, **campos):
            call(alvo + "/decisoes", status, dict(decisao, orientacao=dict(motivo, **campos)), "POST")
        decidir_com(400, codigo="TEXTO_LIVRE")
        decidir_com(400, codigo="CRLV_INVALIDO")
        decidir_com(400, documento="CNH")
        decidir_com(400, revisao=None)
        decidir_com(409, revisao=alheia)
        call(alvo + "/decisoes", 400, dict(decisao, situacao="APROVADO"), "POST")
        call(alvo + "/decisoes", 401, decisao, "POST", token=token)
        self.assertEqual(call(alvo + "/historico", 200), [])
        decidir_com(201)
        resposta = request(rota, 200, token=token)
        analise = resposta["motorista"]["analise"]
        self.assertEqual(analise, {"situacao": "REJEITADO", "codigoPublico": "FOTO_INADEQUADA",
                                   "documentoAfetado": "FOTO_PERFIL",
                                   "orientacaoPublica": "Atualize sua foto de perfil com uma imagem nítida do rosto."})
        for privado in ("anotacao-interna-22", "admin-integracao", "historico", "responsavel"):
            self.assertNotIn(privado, str(resposta))
        self.assertNotIn("FOTO_INADEQUADA", str(request(rota, 200, token=outro)))
        enviar_arquivo("/api/driver/me/documentos/FOTO_PERFIL", token)
        self.assertEqual(request(rota, 200, token=token)["motorista"]["analise"],
                         {"situacao": "PENDENTE", "orientacaoPublica": None})
        evento, abertura = call(alvo + "/historico", 200)
        self.assertEqual((evento["codigo_publico"], evento["revisao_afetada"]), ("FOTO_INADEQUADA", foto))
        self.assertEqual(abertura["situacao"], "PENDENTE")
        decidir_com(409)  # revisão substituída
        decidir(alvo, [], 201, "REJEITADO")
        self.assertNotIn("codigoPublico", request(rota, 200, token=token)["motorista"]["analise"])

    def test_orientacao_veiculo_concorrente(self):
        _, token = self.motorista()
        v = request("/api/driver/veiculos", 201, {"placa": self.placa()}, "POST", token)["id"]
        crlv = "/api/driver/veiculos/" + v + "/crlv"
        revisao = enviar_arquivo(crlv, token)["id"]
        alvo = "validacao/VEICULO/" + v
        causa = {"codigo": "CRLV_INVALIDO", "documento": "CRLV", "revisao": revisao}
        decisao = {"situacao": "REJEITADO", "motivo": "Conferência interna", "orientacao": causa}
        inicio = Barrier(2, timeout=10)
        def rejeitar():
            inicio.wait()
            call(alvo + "/decisoes", (201, 409), decisao, "POST")
        def corrigir():
            inicio.wait()
            return enviar_arquivo(crlv, token)["id"]
        with ThreadPoolExecutor(max_workers=2) as executor:
            futuro = executor.submit(rejeitar)
            atual = executor.submit(corrigir).result()
            futuro.result()
        consulta = lambda: request("/api/driver/me/situacao", 200, token=token)["veiculos"][0]["analise"]
        self.assertEqual(consulta(), {"situacao": "PENDENTE", "orientacaoPublica": None})
        eventos = call(alvo + "/historico", 200)
        self.assertIn([e["situacao"] for e in eventos], ([], ["REJEITADO", "PENDENTE"]))
        if eventos:
            self.assertEqual(eventos[0]["revisao_afetada"], revisao)
        call(alvo + "/decisoes", 409, decisao, "POST")
        causa["revisao"] = atual
        call(alvo + "/decisoes", 201, decisao, "POST")
        self.assertEqual(consulta()["codigoPublico"], "CRLV_INVALIDO")
        self.assertEqual(consulta()["documentoAfetado"], "CRLV")

    def test_conferencia_identidade(self):
        titular, token = self.motorista()
        _, outro = self.motorista()
        alvo = "validacao/MOTORISTA/" + titular
        rota = alvo + "/conferencias-identidade"
        docs = "/api/driver/me/documentos/"
        campos = {"ear": "true", "validade": "2099-01-01"}
        def indicador(esperado):
            conta = request("/api/driver/me", 200, token=token)
            consulta = request("/api/driver/me/situacao", 200, token=token)
            self.assertEqual(conta["nomeVerificado"], esperado)
            motorista = consulta["motorista"]
            for campo in ("nomeVerificado", "identidadeDocumentalVerificada"):
                self.assertEqual(motorista[campo], esperado)
            self.assertFalse(motorista["emailVerificado"] or motorista["celularVerificado"])
            self.assertFalse(consulta["preElegibilidade"]["autorizadoParaCorridas"])
            self.assertEqual(motorista["analise"]["situacao"], "PENDENTE")
            self.assertNotIn("admin-integracao", str(consulta))

        cnh = enviar_arquivo(docs + "CNH", token, campos)["id"]
        foto = enviar_arquivo(docs + "FOTO_PERFIL", token)["id"]
        cadastro_admin = call(alvo, 200)
        pedido = {"revisaoCnh": cnh, "revisaoFoto": foto, "versaoNome": cadastro_admin["versaoNome"],
                  "resultado": "CONFERE"}
        # Mesmo um indicador legado isolado não constitui uma conferência registrada.
        sql(f"UPDATE contas_driver SET nome_verificado=true WHERE usuario_id='{titular}'")
        indicador(False)
        call(rota, 401, pedido, "POST", token=token)
        call(rota, 401, token=outro)
        foto_alheia = enviar_arquivo(docs + "FOTO_PERFIL", outro)["id"]
        call(rota, 409, dict(pedido, revisaoFoto=foto_alheia), "POST")
        self.assertEqual(call(rota, 200), [])
        call(rota, 201, pedido, "POST")
        indicador(True)
        evento, = call(rota, 200)
        for campo in pedido:
            self.assertEqual(evento[campo], pedido[campo])
        self.assertEqual(evento["nomeConferido"], cadastro_admin["nomeMotorista"])
        self.assertEqual(evento["autoria"]["responsavel"], "admin-integracao")
        self.assertTrue(evento["autoria"]["data"])
        alheio = request("/api/driver/me/situacao?motoristaId=" + titular, 200, token=outro)
        self.assertFalse(alheio["motorista"]["identidadeDocumentalVerificada"])
        self.assertNotIn(cnh, str(alheio))
        enviar_arquivo(docs + "RESIDENCIA", token)
        indicador(True)
        call(rota, 201, dict(pedido, resultado="DIVERGENTE"), "POST")
        indicador(False)
        call(rota, 201, pedido, "POST")
        for campo, tipo, extras in (("revisaoCnh", "CNH", campos), ("revisaoFoto", "FOTO_PERFIL", {})):
            novo = enviar_arquivo(docs + tipo, token, extras)["id"]
            indicador(False)
            call(rota, 409, pedido, "POST")
            pedido[campo] = novo
            call(rota, 201, pedido, "POST")
            indicador(True)

        sql(f"UPDATE usuarios SET nome='Nome alterado' WHERE id='{titular}'")
        indicador(False)
        sql(f"UPDATE usuarios SET nome='Motorista Fictício' WHERE id='{titular}'")
        indicador(False)
        self.assertEqual(call(alvo, 200)["versaoNome"], pedido["versaoNome"] + 2)
        call(rota, 409, pedido, "POST")
        self.assertEqual(call(rota, 200)[-1], evento)

    def test_conferencia_simultanea_com_substituicao(self):
        titular, token = self.motorista()
        alvo = "validacao/MOTORISTA/" + titular
        rota = alvo + "/conferencias-identidade"
        docs = "/api/driver/me/documentos/"
        cnh = enviar_arquivo(docs + "CNH", token, {"ear":"true", "validade":"2099-01-01"})["id"]
        foto = enviar_arquivo(docs + "FOTO_PERFIL", token)["id"]
        pedido = {"revisaoCnh": cnh, "revisaoFoto": foto, "versaoNome": call(alvo, 200)["versaoNome"],
                  "resultado": "CONFERE"}
        inicio = Barrier(2, timeout=10)
        def registrar():
            inicio.wait()
            call(rota, (201, 409), pedido, "POST")
        def substituir():
            inicio.wait()
            return enviar_arquivo(docs + "FOTO_PERFIL", token)["id"]
        with ThreadPoolExecutor(max_workers=2) as executor:
            registro = executor.submit(registrar)
            nova = executor.submit(substituir).result()
            registro.result()
        self.assertFalse(request("/api/driver/me", 200, token=token)["nomeVerificado"])
        eventos = call(rota, 200)
        self.assertIn([e["revisaoFoto"] for e in eventos], ([], [foto]))
        call(rota, 409, pedido, "POST")
        call(rota, 201, dict(pedido, revisaoFoto=nova), "POST")
        self.assertTrue(request("/api/driver/me", 200, token=token)["nomeVerificado"])

    def test_contrato_cadastro_e_placa(self):
        dados = cadastro()
        admin = call("usuarios", 201, {"nome": dados["nome"], "email": dados["email"],
                                       "perfil": "MOTORISTA"}, "POST")
        dados = cadastro()
        driver = request("/api/driver/contas", 201, dados, "POST")
        token = request("/api/driver/sessoes", 200, {"identificador": driver["id"],
                        "senha": dados["senha"]}, "POST")["token"]

        respostas = [admin, driver]
        for rota, credencial, campos in [
            ("/api/admin/veiculos", TOKEN, {"motoristaId": admin["id"]}),
            ("/api/driver/veiculos", token, {}),
        ]:
            placa = self.placa()
            placa = placa[:4] + "A" + placa[5:]
            formatada = placa[:3].lower() + "-" + placa[3:].lower()
            request(rota, 400, {**campos, "placa": "INVALIDA"}, "POST", credencial)
            respostas.append(request(rota, 201, {**campos, "placa": formatada}, "POST", credencial))
            request(rota, 409, {**campos, "placa": placa}, "POST", credencial)

        for resposta in respostas:
            self.assertEqual(set(resposta), {"id", "situacao"})
            self.assertEqual(str(UUID(resposta["id"])), resposta["id"])
            self.assertEqual(resposta["situacao"], "PENDENTE")

    def test_veiculos_e_revisoes_por_titular(self):
        motorista, token = self.motorista()
        _, outro = self.motorista()
        decidir("validacao/MOTORISTA/" + motorista, self.documentos_obrigatorios(token), 201)
        situacao = "/api/driver/me/situacao"
        veiculos = "/api/driver/veiculos"
        dados = {"portas": 4, "arCondicionado": True, "anoFabricacao": datetime.date.today().year,
                 "municipio": "0000002"}

        def veiculo_aprovado(dono):
            veiculo = request(veiculos, 201, {"placa": self.placa()}, "POST", dono)["id"]
            rota = veiculos + "/" + veiculo
            request(rota + "/dados", 204, dados, "PUT", dono)
            crlv = enviar_arquivo(rota + "/crlv", dono)["id"]
            decidir("validacao/VEICULO/" + veiculo, [crlv], 201)
            return veiculo, crlv

        alheio, crlv_alheio = veiculo_aprovado(outro)
        consulta = request(situacao, 200, token=token)
        self.assertEqual(consulta["motorista"]["analise"]["situacao"], "APROVADO")
        self.assertEqual(consulta["veiculos"], [])
        self.assertFalse(any(consulta["preElegibilidade"].values()))
        self.assertNotIn(crlv_alheio, str(consulta))
        enviar_arquivo(veiculos + "/" + alheio + "/crlv", token, status=404)

        primeiro, antigo = veiculo_aprovado(token)
        segundo, intacto = veiculo_aprovado(token)
        rota = veiculos + "/" + primeiro
        novo = enviar_arquivo(rota + "/crlv", token)["id"]
        consulta = request(situacao, 200, token=token)
        por_id = {v["id"]: v for v in consulta["veiculos"]}
        self.assertEqual(set(por_id), {primeiro, segundo})
        self.assertEqual(por_id[primeiro]["crlv"]["revisaoAtual"], novo)
        self.assertEqual(por_id[primeiro]["analise"]["situacao"], "PENDENTE")
        self.assertEqual(por_id[segundo]["crlv"]["revisaoAtual"], intacto)
        self.assertEqual(por_id[segundo]["analise"]["situacao"], "APROVADO")
        self.assertEqual(consulta["preElegibilidade"],
                         {"motoristaEVeiculoAprovados": True, "autorizadoParaCorridas": False})
        self.assertNotIn(antigo, str(consulta))
        alvo = "validacao/VEICULO/" + primeiro
        for revisao in (antigo, intacto, crlv_alheio):
            call(alvo + "/documentos/" + revisao, 404)
            decidir(alvo, [revisao], 422)
        self.assertEqual(request(veiculos + "/" + alheio, 200, token=outro)["revisaoCrlv"], crlv_alheio)

    def test_consulta_durante_substituicao_e_decisao(self):
        motorista, token = self.motorista()
        alvo = "validacao/MOTORISTA/" + motorista
        ids = self.documentos_obrigatorios(token)
        antiga = ids[-1]
        inicio = Barrier(3, timeout=10)

        def substituir():
            inicio.wait()
            return enviar_arquivo("/api/driver/me/documentos/RESIDENCIA", token)["id"]

        def aprovar():
            inicio.wait()
            # Se a substituição vencer o bloqueio, a revisão apresentada já estará obsoleta.
            decidir(alvo, ids, (201, 422))

        def consultar():
            inicio.wait()
            return [request("/api/driver/me/situacao", 200, token=token)["motorista"] for _ in range(8)]

        with ThreadPoolExecutor(max_workers=3) as executor:
            envio = executor.submit(substituir)
            decisao = executor.submit(aprovar)
            leituras = executor.submit(consultar)
            nova = envio.result()
            decisao.result()
            amostras = leituras.result()

        historico = call(alvo + "/historico", 200)
        estados = [h["situacao"] for h in historico]
        self.assertIn(estados, ([], ["APROVADO", "PENDENTE"]))
        if historico:
            self.assertEqual(set(historico[0]["revisoes_conferidas"]), set(ids))
        for motorista in amostras:
            doc, = [d for d in motorista["documentos"] if d["tipo"] == "RESIDENCIA"]
            estado = motorista["analise"]["situacao"]
            self.assertIn((estado, doc["revisaoAtual"]),
                          {("PENDENTE", antiga), ("PENDENTE", nova), ("APROVADO", antiga)})
        final = request("/api/driver/me/situacao", 200, token=token)["motorista"]
        self.assertEqual(final["analise"]["situacao"], "PENDENTE")
        residencia, = [d for d in final["documentos"] if d["tipo"] == "RESIDENCIA"]
        self.assertEqual(residencia["revisaoAtual"], nova)

    def test_situacao_e_rejeicao(self):
        titular, token = self.motorista()
        _, outro = self.motorista()
        rota = "/api/driver/me/situacao"
        request(rota, 401)
        request(rota, 401, token=TOKEN)
        inicial = request(rota, 200, token=token)
        motorista = inicial["motorista"]
        self.assertEqual(motorista["id"], titular)
        self.assertFalse(any(motorista[k] for k in ("nomeVerificado", "emailVerificado", "celularVerificado")))
        self.assertEqual(inicial["veiculos"], [])
        self.assertFalse(any(inicial["preElegibilidade"].values()))
        docs = motorista["documentos"]
        self.assertEqual({d["tipo"] for d in docs if d["obrigatorio"]},
                         {"CNH", "FOTO_PERFIL", "RESIDENCIA", "ANTECEDENTES"})
        self.assertEqual([d["tipo"] for d in docs if not d["obrigatorio"]], ["TOXICOLOGICO"])
        self.assertTrue(all(d["revisaoAtual"] is None for d in docs))

        envio = "/api/driver/me/documentos/RESIDENCIA"
        antiga = enviar_arquivo(envio, token)["id"]
        decidir("validacao/MOTORISTA/" + titular, [], 201, "REJEITADO")
        rejeitado = request(rota, 200, token=token)
        analise = rejeitado["motorista"]["analise"]
        self.assertEqual(analise, {"situacao": "REJEITADO",
                                 "orientacaoPublica": "Revise os dados e documentos deste cadastro."})
        self.assertNotIn("Conferência manual de teste", str(rejeitado))
        self.assertNotIn("admin-integracao", str(rejeitado))
        alheio = request(rota + "?motoristaId=" + titular, 200, token=outro)
        self.assertNotIn(titular, str(alheio))
        self.assertNotIn(antiga, str(alheio))

        atual = enviar_arquivo(envio, token)["id"]
        reaberto = request(rota, 200, token=token)["motorista"]
        self.assertEqual(reaberto["analise"], {"situacao": "PENDENTE", "orientacaoPublica": None})
        residencia, = [d for d in reaberto["documentos"] if d["tipo"] == "RESIDENCIA"]
        self.assertEqual(residencia["revisaoAtual"], atual)
        self.assertNotIn(antiga, str(reaberto))

    def test_driver_admin(self):
        id_, dono = self.motorista()
        outro_id, outro = self.motorista()
        veiculos = "/api/driver/veiculos"
        docs = "/api/driver/me/documentos/"
        placa = self.placa()
        request(veiculos, 401, {"placa":placa}, "POST")
        request(veiculos, 401, token=TOKEN)
        v = request(veiculos, 201, {"placa":placa,"motoristaId":outro_id}, "POST", dono)["id"]
        rota = veiculos + "/" + v
        dados = {"portas":4,"arCondicionado":True,"anoFabricacao":datetime.date.today().year,"municipio":"0000002"}
        self.assertEqual(request(veiculos, 200, token=outro), [])
        self.assertEqual(request(veiculos, 200, token=dono)[0]["id"], v)
        request(rota, 404, token=outro)
        request(rota + "/dados", 404, dados, "PUT", outro)
        enviar_arquivo(rota + "/crlv", outro, status=404)
        enviar_arquivo(docs + "CNH", None, status=401)
        call("validacao/pendentes", 401, token=dono)
        request(veiculos, 409, {"placa":placa}, "POST", outro)
        situacao = "/api/driver/me/situacao"
        pendente, = request(situacao, 200, token=dono)["veiculos"]
        self.assertFalse(pendente["dadosTecnicosInformados"])
        self.assertTrue(pendente["crlv"]["obrigatorio"])
        self.assertIsNone(pendente["crlv"]["revisaoAtual"])
        self.assertEqual(request(situacao, 200, token=outro)["veiculos"], [])
        decidir("validacao/VEICULO/" + v, [], 201, "REJEITADO")
        rejeitado, = request(situacao, 200, token=dono)["veiculos"]
        self.assertEqual(rejeitado["analise"]["situacao"], "REJEITADO")
        request(rota + "/dados", 204, dados, "PUT", dono)
        crlv = enviar_arquivo(rota + "/crlv", dono, image=pdf_teste())["id"]
        self.assertEqual(request(rota, 200, token=dono)["dados"], dados)
        self.assertEqual(request(rota, 200, token=dono)["revisaoCrlv"], crlv)
        enviar_arquivo(docs + "CRLV", dono, status=400)
        enviar_arquivo(docs + "FOTO_PERFIL", dono, image=pdf_teste(), status=400)
        cnh = enviar_arquivo(docs + "CNH", dono, {"ear":"true","validade":"2099-01-01"}, pdf_teste())["id"]
        ids = [enviar_arquivo(docs + tipo, dono)["id"] for tipo in ("ANTECEDENTES","FOTO_PERFIL","RESIDENCIA")]
        motorista = "validacao/MOTORISTA/" + id_
        veiculo = "validacao/VEICULO/" + v
        fila = {item["id"] for item in call("validacao/pendentes", 200)}
        self.assertTrue({id_, v}.issubset(fila))
        self.assertEqual(call("validacao/MOTORISTA/" + outro_id, 200)["documentos"], [])
        self.assertTrue(call(veiculo + "/documentos/" + crlv, 200).startswith(b"%PDF-"))
        decidir(motorista, ids + [cnh], 201)
        decidir(veiculo, [crlv], 201)
        self.assertEqual(request(rota, 200, token=dono)["situacao"], "APROVADO")
        aprovado = request(situacao, 200, token=dono)
        self.assertEqual(aprovado["preElegibilidade"],
                         {"motoristaEVeiculoAprovados": True, "autorizadoParaCorridas": False})
        self.assertFalse(aprovado["motorista"]["nomeVerificado"])
        self.assertTrue(aprovado["veiculos"][0]["dadosTecnicosInformados"])
        novo = enviar_arquivo(rota + "/crlv", dono)["id"]
        revisado = request(situacao, 200, token=dono)
        self.assertFalse(revisado["preElegibilidade"]["motoristaEVeiculoAprovados"])
        self.assertEqual(revisado["veiculos"][0]["crlv"]["revisaoAtual"], novo)
        self.assertNotIn(crlv, str(revisado))
        self.assertNotEqual(novo, crlv)
        self.assertEqual(request(rota, 200, token=dono)["situacao"], "PENDENTE")
        self.assertEqual(request("/api/driver/me", 200, token=dono)["situacao"], "APROVADO")
        decidir(veiculo, [crlv], 422)
        decidir(veiculo, [novo], 201)
        enviar_arquivo(docs + "RESIDENCIA", dono, image=pdf_teste())
        enviar_arquivo(docs + "TOXICOLOGICO", dono)
        self.assertEqual(request("/api/driver/me", 200, token=dono)["situacao"], "PENDENTE")
        for alvo in (motorista, veiculo):
            historico = call(alvo + "/historico", 200)
            reaberturas = [h for h in historico if h["situacao"] == "PENDENTE"]
            self.assertEqual(len(reaberturas), 2 if alvo == veiculo else 1)
            self.assertTrue(all(h["responsavel"] == "driver:" + id_ for h in reaberturas))

    def test_cota_uploads_manuais(self):
        id_, token = self.motorista()
        _, outro = self.motorista()
        v = request("/api/driver/veiculos", 201, {"placa": self.placa()}, "POST", token)["id"]
        # 20 uploads compartilhados entre tipos pessoais e CRLV manual do veículo; 21º retorna 429.
        ultima_foto = None
        for i in range(10):
            ultima_foto = enviar_arquivo("/api/driver/me/documentos/FOTO_PERFIL", token)["id"]
            enviar_arquivo(f"/api/driver/veiculos/{v}/crlv", token)
        enviar_arquivo("/api/driver/me/documentos/RESIDENCIA", token, status=429)
        enviar_arquivo(f"/api/driver/veiculos/{v}/crlv", token, status=429)
        # Revisão anterior preservada após 429; outro titular não é afetado.
        situacao = request("/api/driver/me/situacao", 200, token=token)
        fotos = [d for d in situacao["motorista"]["documentos"] if d["tipo"] == "FOTO_PERFIL"]
        self.assertEqual(fotos[0]["revisaoAtual"], ultima_foto)
        enviar_arquivo("/api/driver/me/documentos/FOTO_PERFIL", outro)

    def test_desvinculacao_antes_de_mutacoes_em_espera(self):
        _, token = self.motorista()
        dados = dict(portas=4, arCondicionado=True, anoFabricacao=datetime.date.today().year,
                     municipio="0000002")
        base = "/api/driver/veiculos"
        veiculo = request(base, 201, {"placa": self.placa()}, "POST", token)["id"]
        driver = f"{base}/{veiculo}"
        admin = f"validacao/VEICULO/{veiculo}"
        request(driver + "/dados", 204, dados, "PUT", token)
        revisao = enviar_arquivo(driver + "/crlv", token)["id"]

        # O bloqueio externo força o DELETE a aguardar antes das cinco mutações.
        # Só liberamos a linha depois de observar cada espera no PostgreSQL.
        with ThreadPoolExecutor(max_workers=6) as executor, subprocess.Popen(
                [os.environ.get("PSQL", "psql"), "-XqAt", "-v", "ON_ERROR_STOP=1"],
                stdin=subprocess.PIPE, stdout=subprocess.PIPE, text=True) as trava:
            trava.stdin.write(f"BEGIN; SELECT pg_backend_pid() FROM veiculos WHERE id='{UUID(veiculo)}' FOR UPDATE;\n")
            trava.stdin.flush()
            pid = int(trava.stdout.readline())
            def aguardar_fila(total):
                limite = time.monotonic() + 15
                while time.monotonic() < limite:
                    bloqueados = sql(f"""
                        WITH RECURSIVE fila(pid) AS (
                            SELECT {pid} UNION
                            SELECT a.pid FROM pg_stat_activity a JOIN fila f
                                ON f.pid = ANY(pg_blocking_pids(a.pid))
                            WHERE a.datname=current_database()
                        ) SELECT count(*) - 1 FROM fila
                    """)
                    if int(bloqueados) >= total:
                        return
                self.fail(f"Fila de bloqueios incompleta: {bloqueados}/{total}")

            try:
                remocao = executor.submit(request, driver, 204, method="DELETE", token=token)
                aguardar_fila(1)
                alterados = dict(dados, portas=5)
                operacoes = [
                    executor.submit(call, admin + "/dados", 409, alterados, "PUT"),
                    executor.submit(enviar_arquivo, "/api/admin/" + admin + "/documentos/CRLV", TOKEN, status=409),
                    executor.submit(decidir, admin, [revisao], 409),
                    executor.submit(request, driver + "/dados", 404, alterados, "PUT", token),
                    executor.submit(enviar_arquivo, driver + "/crlv", token, status=404),
                ]
                aguardar_fila(1 + len(operacoes))
            finally:
                trava.communicate("ROLLBACK;\n", timeout=10)
            remocao.result()
            for operacao in operacoes:
                operacao.result()

        consulta = call(admin, 200)
        self.assertTrue(consulta["desvinculado"])
        self.assertEqual(consulta["situacao"], "PENDENTE")
        self.assertEqual(consulta["dadosVeiculo"][0]["portas"], 4)
        self.assertEqual(consulta["documentos"][0]["id"], revisao)
        self.assertEqual(call(admin + "/historico", 200), [])

    def test_desvinculacao_veicular_preserva_historico_unicidade_e_bloqueia_mutacoes(self):
        motorista, token = self.motorista()
        _, outro = self.motorista()
        decidir("validacao/MOTORISTA/" + motorista, self.documentos_obrigatorios(token), 201)
        dados = {
            "portas": 4,
            "arCondicionado": True,
            "anoFabricacao": datetime.date.today().year,
            "municipio": "0000002",
        }
        veiculos = "/api/driver/veiculos"
        situacao = "/api/driver/me/situacao"

        # Cria veículo pendente, veículo aprovado e veículo rejeitado.
        placa_aprovada = self.placa()
        v_pendente = request(veiculos, 201, {"placa": self.placa()}, "POST", token)["id"]
        v_aprovado = request(veiculos, 201, {"placa": placa_aprovada}, "POST", token)["id"]
        request(f"{veiculos}/{v_aprovado}/dados", 204, dados, "PUT", token)
        crlv_aprovado = enviar_arquivo(f"{veiculos}/{v_aprovado}/crlv", token)["id"]
        decidir(f"validacao/VEICULO/{v_aprovado}", [crlv_aprovado], 201)

        v_rejeitado = request(veiculos, 201, {"placa": self.placa()}, "POST", token)["id"]
        request(f"{veiculos}/{v_rejeitado}/dados", 204, dados, "PUT", token)
        enviar_arquivo(f"{veiculos}/{v_rejeitado}/crlv", token)
        call(f"validacao/VEICULO/{v_rejeitado}/decisoes", 201, {"situacao": "REJEITADO", "motivo": "Teste"}, "POST")

        self.assertTrue(request(situacao, 200, token=token)["preElegibilidade"]["motoristaEVeiculoAprovados"])

        # Outro motorista e veículo inexistente recebem 404.
        request(f"{veiculos}/{v_aprovado}", 404, method="DELETE", token=outro)
        request(f"{veiculos}/00000000-0000-0000-0000-000000000000", 404, method="DELETE", token=token)

        # Desvincula o veículo aprovado (idempotente na repetição).
        request(f"{veiculos}/{v_aprovado}", 204, method="DELETE", token=token)
        request(f"{veiculos}/{v_aprovado}", 204, method="DELETE", token=token)

        # Pré-elegibilidade atualizada e lista Driver não exibe mais o veículo.
        atual = request(situacao, 200, token=token)
        self.assertFalse(atual["preElegibilidade"]["motoristaEVeiculoAprovados"])
        self.assertEqual({v["id"] for v in atual["veiculos"]}, {v_pendente, v_rejeitado})
        self.assertEqual({v["id"] for v in request(veiculos, 200, token=token)}, {v_pendente, v_rejeitado})
        request(f"{veiculos}/{v_aprovado}", 404, token=token)

        # Novas alterações pelo Driver são bloqueadas após desvinculação.
        request(f"{veiculos}/{v_aprovado}/dados", 404, dados, "PUT", token)
        enviar_arquivo(f"{veiculos}/{v_aprovado}/crlv", token, status=404)

        # Unicidade da placa preservada (nem outro motorista nem o mesmo podem recadastrar).
        request(veiculos, 409, {"placa": placa_aprovada}, "POST", outro)
        request(veiculos, 409, {"placa": placa_aprovada}, "POST", token)

        # Desvincula também pendente e rejeitado; Admin preserva histórico/documentos e bloqueia decisão.
        request(f"{veiculos}/{v_pendente}", 204, method="DELETE", token=token)
        request(f"{veiculos}/{v_rejeitado}", 204, method="DELETE", token=token)

        detalhe_admin = call(f"validacao/VEICULO/{v_aprovado}", 200)
        self.assertTrue(detalhe_admin["desvinculado"])
        self.assertEqual(detalhe_admin["situacao"], "APROVADO")
        self.assertEqual(detalhe_admin["documentos"][0]["id"], crlv_aprovado)
        call(f"validacao/VEICULO/{v_aprovado}/documentos/{crlv_aprovado}", 200)

        # Admin não pode aprovar/decidir nem editar veículo pendente já desvinculado.
        request(f"{veiculos}/{v_pendente}/dados", 404, dados, "PUT", token)
        call(f"validacao/VEICULO/{v_pendente}/decisoes", 409, {"situacao": "REJEITADO", "motivo": "Bloqueado"}, "POST")
        call(f"validacao/VEICULO/{v_pendente}/dados", 409, dados, "PUT")
        pendentes = call("validacao/pendentes", 200)
        self.assertNotIn(v_pendente, {item["id"] for item in pendentes})
        removidos = {v_aprovado, v_pendente, v_rejeitado}
        self.assertTrue(removidos.isdisjoint(item["id"] for item in call("validacao/fila", 200)))
        fila = {item["id"]: item for item in call("validacao/fila?incluirDesvinculados=true", 200)}
        self.assertTrue(fila[v_aprovado]["desvinculado"])
        self.assertFalse(fila[v_pendente]["prontoParaAnalise"])

    def test_revalidacao_individualizada_conferencia_e_download_proprio(self):
        sql("DELETE FROM limites_driver")
        motorista, token = self.motorista()
        _, outro = self.motorista()
        self.assertFalse(request("/api/driver/me", 200, token=token)["jaAprovado"])

        revisoes = self.documentos_obrigatorios(token)
        docs_por_tipo = {
            d["tipo"]: d["revisaoAtual"]
            for d in request("/api/driver/me/situacao", 200, token=token)["motorista"]["documentos"]
            if d["revisaoAtual"]
        }
        call(
            f"validacao/MOTORISTA/{motorista}/conferencias-identidade",
            201,
            {
                "versaoNome": 1,
                "revisaoCnh": docs_por_tipo["CNH"],
                "revisaoFoto": docs_por_tipo["FOTO_PERFIL"],
                "resultado": "CONFERE",
            },
            "POST",
        )
        decidir("validacao/MOTORISTA/" + motorista, revisoes, 201)
        self.assertTrue(request("/api/driver/me", 200, token=token)["jaAprovado"])

        # Titular baixa própria foto de perfil e CRLV; outro motorista recebe 404.
        request("/api/driver/me/documentos/FOTO_PERFIL", 200, token=token)
        veiculo = request("/api/driver/veiculos", 201, {"placa": self.placa()}, "POST", token)["id"]
        enviar_arquivo(f"/api/driver/veiculos/{veiculo}/crlv", token)
        request(f"/api/driver/veiculos/{veiculo}/crlv", 200, token=token)
        request(f"/api/driver/veiculos/{veiculo}/crlv", 404, token=outro)
        request(f"/api/driver/veiculos/{veiculo}", 204, method="DELETE", token=token)
        request(f"/api/driver/veiculos/{veiculo}/crlv", 404, token=token)

        # Substitui apenas RESIDENCIA: CNH, FOTO_PERFIL, ANTECEDENTES e identidade permanecem válidos;
        # RESIDENCIA passa a exigir nova conferência; jaAprovado segue true com situacao PENDENTE.
        nova_residencia = enviar_arquivo("/api/driver/me/documentos/RESIDENCIA", token)["id"]
        conta = request("/api/driver/me", 200, token=token)
        self.assertEqual(conta["situacao"], "PENDENTE")
        self.assertTrue(conta["jaAprovado"])

        detalhe = call("validacao/MOTORISTA/" + motorista, 200)
        preservadas = set(detalhe["revisoesConferidasAnteriores"])
        self.assertEqual(
            preservadas,
            {docs_por_tipo["CNH"], docs_por_tipo["FOTO_PERFIL"], docs_por_tipo["ANTECEDENTES"]},
        )
        self.assertNotIn(nova_residencia, preservadas)
        self.assertTrue(detalhe["identidadeConferidaVigente"])

        # Tentar aprovar com a revisão antiga de RESIDENCIA falha (422).
        call(
            f"validacao/MOTORISTA/{motorista}/decisoes",
            422,
            {
                "situacao": "APROVADO",
                "motivo": "Revisão antiga",
                "identidadeConferida": True,
                "documentosConferidos": revisoes,
            },
            "POST",
        )

        # Substituir CNH invalida a conferência de identidade vigente.
        enviar_arquivo("/api/driver/me/documentos/CNH", token, {"ear": "true", "validade": "2099-01-01"})
        detalhe_pos_cnh = call("validacao/MOTORISTA/" + motorista, 200)
        self.assertFalse(detalhe_pos_cnh["identidadeConferidaVigente"])
        self.assertNotIn(docs_por_tipo["CNH"], detalhe_pos_cnh["revisoesConferidasAnteriores"])

        # Cadastro legado sem revisoes_conferidas não presume conferências individuais.
        sql(f"UPDATE decisoes_cadastro SET revisoes_conferidas = NULL WHERE motorista_id = '{UUID(motorista)}'")
        detalhe_legado = call("validacao/MOTORISTA/" + motorista, 200)
        self.assertEqual(detalhe_legado["revisoesConferidasAnteriores"], [])


if __name__ == "__main__":
    unittest.main(verbosity=2)
