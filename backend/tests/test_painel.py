"""Fluxo fictício do painel com Chrome e o backend/banco exclusivos da suíte HTTP."""
import datetime
import os
import unittest
import uuid

from selenium import webdriver
from selenium.webdriver.common.by import By
from selenium.webdriver.support.ui import Select, WebDriverWait
from test_validacao import (SessaoAdminHttp, URL, call, criar_conta_admin,
                            definir_sessao_admin, pdf_teste, remover_conta_admin,
                            sql, upload)


class Painel(unittest.TestCase):
    def _criar_navegador(self):
        opcoes = webdriver.ChromeOptions()
        opcoes.add_argument("--headless=new")
        opcoes.add_argument("--no-sandbox")
        opcoes.add_argument("--disable-dev-shm-usage")
        opcoes.add_argument("--disable-gpu")
        opcoes.add_argument("--disable-extensions")
        opcoes.add_argument("--no-first-run")
        opcoes.add_argument("--disable-background-networking")
        opcoes.add_argument("--window-size=1440,1080")
        opcoes.set_capability("goog:loggingPrefs", {"browser": "SEVERE"})
        navegador = webdriver.Chrome(options=opcoes)
        self.addCleanup(navegador.quit)
        return navegador

    def _login_navegador(self, navegador, espera, email, senha, identificador):
        campo = lambda id_el: navegador.find_element(By.ID, id_el)
        navegador.get(URL + "/admin/index.html")
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        campo("email").send_keys(email)
        campo("senha").send_keys("SenhaIncorreta!999")
        campo("alternarSenha").click()
        self.assertEqual(campo("senha").get_attribute("type"), "text")
        campo("alternarSenha").click()
        self.assertEqual(campo("senha").get_attribute("type"), "password")
        campo("entrar").click()
        espera.until(lambda _: "inválidos" in campo("erro").text)

        campo("senha").clear()
        campo("senha").send_keys(senha)
        campo("entrar").click()
        espera.until(lambda _: "/admin/index.html" in navegador.current_url
                     and identificador in campo("adminIdentificacao").text
                     and campo("aviso").text == "Fila atualizada.")
        self.assertEqual(navegador.execute_script("return localStorage.length + sessionStorage.length;"), 0)

    def _verificar_sem_erros_csp(self, navegador):
        graves = [e["message"] for e in navegador.get_log("browser")
                  if "Content Security Policy" in e.get("message", "") or "Refused to" in e.get("message", "")]
        self.assertEqual(graves, [])

    def _abrir_cadastro(self, navegador, espera, descricao):
        campo = lambda id_el: navegador.find_element(By.ID, id_el)
        espera.until(lambda _: descricao in campo("fila").text)
        campo("fila").find_element(By.XPATH, ".//button[contains(.,'" + descricao + "')]").click()
        espera.until(lambda _: descricao in campo("titulo").text
                     and campo("resultado").is_displayed()
                     and campo("aviso").text == "Consulta concluída.")

    def _conferir_documento(self, navegador, espera, linha):
        campo = lambda id_el: navegador.find_element(By.ID, id_el)
        checkbox = linha.find_element(By.TAG_NAME, "input")
        linha.find_element(By.TAG_NAME, "button").click()
        espera.until(lambda _: campo("visor").is_displayed()
                     and campo("imagem").is_displayed()
                     and checkbox.is_enabled())
        checkbox.click()
        campo("fechar").click()
        espera.until(lambda _: not campo("visor").is_displayed())

    def test_revisao_no_navegador(self):
        self.assertTrue(os.environ["PGDATABASE"].endswith("_test"))
        admin_email = f"painel-teste-{uuid.uuid4().hex[:8]}@fairgo.local"
        admin_senha = "SenhaPainel!123"
        admin_id = criar_conta_admin("painel-teste", "Operador Painel", admin_email, admin_senha)
        self.addCleanup(remover_conta_admin, admin_id)
        definir_sessao_admin(SessaoAdminHttp(admin_email, admin_senha))
        self.addCleanup(definir_sessao_admin, None)

        nome = "Motorista " + uuid.uuid4().hex
        motorista = call("usuarios", 201, {"nome": nome, "email": uuid.uuid4().hex + "@example.com",
                                           "perfil": "MOTORISTA"}, "POST")["id"]
        placa = "WEB" + str(uuid.uuid4().int % 10000).zfill(4)
        veiculo = call("veiculos", 201, {"placa": placa, "motoristaId": motorista}, "POST")["id"]
        def entrada(id_cadastro):
            return next(i for i in call("validacao/fila", 200) if i["id"] == id_cadastro)

        call("validacao/fila", 401, token=None)
        inicial = entrada(motorista)
        self.assertFalse(inicial["prontoParaAnalise"])
        self.assertEqual(set(inicial["ausentes"]), {"CNH", "ANTECEDENTES", "RESIDENCIA", "FOTO_PERFIL"})
        self.assertEqual(inicial["enviados"], [])
        self.assertFalse(entrada(veiculo)["dadosTecnicosPresentes"])
        for tipo in ("ANTECEDENTES", "FOTO_PERFIL", "RESIDENCIA", "CNH"):
            upload("validacao/MOTORISTA/" + motorista, tipo,
                   {"ear": "true", "validade": "2099-12-31"} if tipo == "CNH" else {})
        rota = "validacao/VEICULO/" + veiculo
        doc = upload(rota, "CRLV")
        self.assertFalse(entrada(veiculo)["prontoParaAnalise"])
        self.assertEqual(entrada(veiculo)["enviados"], ["CRLV"])
        self.assertTrue(entrada(motorista)["prontoParaAnalise"])
        self.assertEqual(entrada(motorista)["situacao"], "PENDENTE")
        call(rota + "/dados", 204, {"portas": 4, "arCondicionado": True,
                                    "anoFabricacao": datetime.date.today().year, "municipio": "0000002"}, "PUT")
        call("validacao/pendentes", 401, token=None)
        call(rota + "/documentos/" + doc["id"], 401, token=None)

        navegador = self._criar_navegador()
        espera = WebDriverWait(navegador, 15)
        def campo(id_elemento):
            return navegador.find_element(By.ID, id_elemento)

        self._login_navegador(navegador, espera, admin_email, admin_senha, "painel-teste")
        espera.until(lambda _: placa in campo("prontos").text)
        self.assertTrue(entrada(veiculo)["prontoParaAnalise"])

        # Preservação da sessão após atualizar a página.
        navegador.refresh()
        espera.until(lambda _: "/admin/index.html" in navegador.current_url
                     and "painel-teste" in campo("adminIdentificacao").text
                     and placa in campo("prontos").text)

        filtro = Select(campo("filtro"))
        filtro.select_by_value("VEICULO")
        self.assertNotIn(nome, campo("fila").text)
        self.assertIn(placa, campo("prontos").text)
        filtro.select_by_value("")
        def total(grupo):
            return int(navegador.find_element(By.CSS_SELECTOR, "[data-total='" + grupo + "']").text)

        # Envio externo muda os indicadores com o painel aberto (atualização periódica de 15 s).
        extra = "Motorista incompleto " + uuid.uuid4().hex
        id_extra = call("usuarios", 201, {"nome": extra, "email": uuid.uuid4().hex + "@example.com",
                                         "perfil": "MOTORISTA"}, "POST")["id"]
        WebDriverWait(navegador, 25).until(lambda _: extra in campo("incompletos").text)
        incompletos, prontos = total("incompletos"), total("prontos")
        for tipo_doc in ("CNH", "ANTECEDENTES", "RESIDENCIA", "FOTO_PERFIL"):
            upload("validacao/MOTORISTA/" + id_extra, tipo_doc,
                   {"ear": "true", "validade": "2099-12-31"} if tipo_doc == "CNH" else {})
        WebDriverWait(navegador, 25).until(lambda _: extra in campo("prontos").text)
        self.assertEqual(total("incompletos"), incompletos - 1)
        self.assertEqual(total("prontos"), prontos + 1)
        for descricao, resultado in [(nome, "REJEITADO"), (placa, "APROVADO"), (nome, "APROVADO")]:
            conferir_identidade = descricao == nome and resultado == "APROVADO"
            if conferir_identidade:
                upload("validacao/MOTORISTA/" + motorista, "RESIDENCIA", image=pdf_teste())
                campo("atualizarFila").click()
                espera.until(lambda _: campo("aviso").text == "Fila atualizada." and nome in campo("prontos").text)
            self._abrir_cadastro(navegador, espera, descricao)
            linhas = campo("documentos").find_elements(By.TAG_NAME, "li")
            for linha in linhas if conferir_identidade else linhas[:1]:
                self._conferir_documento(navegador, espera, linha)
            if conferir_identidade:
                campo("identidade").click()
            if resultado == "REJEITADO":
                Select(campo("codigoPublico")).select_by_value("RESIDENCIA_INVALIDA")
                self.assertTrue(campo("docPublico").get_attribute("value"))
            botao = campo("decisao").find_element(By.CSS_SELECTOR, "button[value='" + resultado + "']")
            botao.click()
            self.assertFalse(campo("motivo").get_property("validity")["valid"])
            campo("motivo").send_keys("Análise fictícia")
            botao.click()
            navegador.switch_to.alert.dismiss()
            grupo = "aprovados" if resultado == "APROVADO" else "rejeitados"
            antes, prontos = total(grupo), total("prontos")
            self.assertIn("PENDENTE", campo("situacao").text)
            botao.click()
            navegador.switch_to.alert.accept()
            espera.until(lambda _: campo("aviso").text == "Decisão registrada.")
            self.assertIn(resultado, campo("situacao").text)
            self.assertIn("Análise fictícia", campo("historico").text)
            self.assertIn("painel-teste", campo("historico").text)
            if resultado == "REJEITADO":
                self.assertIn("RESIDENCIA_INVALIDA", campo("historico").text)
                self.assertIn("RESIDENCIA_INVALIDA", campo("rejeitados").text)
            self.assertNotIn(descricao, campo("fila").text)
            self.assertIn(descricao, campo(grupo).text)
            self.assertEqual(total(grupo), antes + 1)
            self.assertEqual(total("prontos"), prontos - 1)
        self.assertEqual(campo("vigencia").text, "Sem conferência vigente.")
        for tipo in ("CNH", "FOTO_PERFIL"):
            linha = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='" + tipo + "']]")
            self._conferir_documento(navegador, espera, linha)
        Select(campo("parecer")).select_by_value("CONFERE")
        campo("conferencia").find_element(By.TAG_NAME, "button").click()
        navegador.switch_to.alert.accept()
        espera.until(lambda _: campo("aviso").text == "Conferência registrada.")
        self.assertIn("CONFERE", campo("vigencia").text)
        self.assertIn("APROVADO", campo("situacao").text)
        self._verificar_sem_erros_csp(navegador)

        # O arquivo histórico permite consulta, sem contar o veículo como aprovado ativo.
        sql(f"UPDATE veiculos SET desvinculado_em=now(), desvinculado_por='teste' WHERE id='{veiculo}'")
        campo("atualizarFila").click()
        espera.until(lambda _: placa in campo("desvinculados").text)
        for grupo in ("incompletos", "prontos", "aprovados", "rejeitados"):
            self.assertNotIn(placa, campo(grupo).text)
        campo("desvinculados").find_element(By.XPATH, f".//button[contains(.,'{placa}')]").click()
        espera.until(lambda _: "Desvinculado" in campo("situacao").text)
        self.assertIn("Análise fictícia", campo("historico").text)
        self.assertFalse(campo("decisao").is_displayed())
        self.assertFalse(campo("documentos").find_elements(By.CSS_SELECTOR, "input[type=checkbox]"))
        self.assertIn("Visualizar CRLV", campo("documentos").text)

        # Logout encerra sessão e redireciona ao login.
        campo("sair").click()
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        navegador.get(URL + "/admin/index.html")
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)

    def test_preservacao_e_invalidacao_conferencia_documental(self):
        self.assertTrue(os.environ["PGDATABASE"].endswith("_test"))
        admin_email = f"painel-adm-{uuid.uuid4().hex[:8]}@fairgo.local"
        admin_senha = "SenhaAdm001!123"
        admin_id = criar_conta_admin("painel-adm-001", "Operador ADM-001", admin_email, admin_senha)
        self.addCleanup(remover_conta_admin, admin_id)
        definir_sessao_admin(SessaoAdminHttp(admin_email, admin_senha))
        self.addCleanup(definir_sessao_admin, None)

        def criar_motorista_pronto(prefixo):
            nome = prefixo + " " + uuid.uuid4().hex
            mid = call("usuarios", 201, {"nome": nome, "email": uuid.uuid4().hex + "@example.com",
                                         "perfil": "MOTORISTA"}, "POST")["id"]
            for tipo in ("ANTECEDENTES", "FOTO_PERFIL", "RESIDENCIA", "CNH"):
                upload("validacao/MOTORISTA/" + mid, tipo,
                       {"ear": "true", "validade": "2099-12-31"} if tipo == "CNH" else {})
            return nome, mid

        nome_a, motorista_a = criar_motorista_pronto("Motorista A")
        nome_b, _ = criar_motorista_pronto("Motorista B")

        navegador = self._criar_navegador()
        espera = WebDriverWait(navegador, 15)
        def campo(id_elemento):
            return navegador.find_element(By.ID, id_elemento)
        def checkbox_doc(tipo):
            return campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='" + tipo + "']]//input")

        self._login_navegador(navegador, espera, admin_email, admin_senha, "painel-adm-001")
        espera.until(lambda _: nome_a in campo("prontos").text and nome_b in campo("prontos").text)

        # 1. Abre e marca todos os documentos do Motorista A e registra conferência de identidade.
        self._abrir_cadastro(navegador, espera, nome_a)
        for linha in campo("documentos").find_elements(By.TAG_NAME, "li"):
            self._conferir_documento(navegador, espera, linha)
        Select(campo("parecer")).select_by_value("CONFERE")
        campo("conferencia").find_element(By.TAG_NAME, "button").click()
        navegador.switch_to.alert.accept()
        espera.until(lambda _: campo("aviso").text == "Conferência registrada.")

        # Marcações documentais preservadas; confirmação explícita de identidade continua desmarcada.
        for tipo in ("CNH", "FOTO_PERFIL", "ANTECEDENTES", "RESIDENCIA"):
            cb = checkbox_doc(tipo)
            self.assertTrue(cb.is_enabled(), tipo)
            self.assertTrue(cb.is_selected(), tipo)
        self.assertFalse(campo("identidade").is_selected())
        campo("motivo").send_keys("Conferência preservada")
        campo("decisao").find_element(By.CSS_SELECTOR, "button[value='APROVADO']").click()
        self.assertEqual(campo("aviso").text, "Confirme a conferência de identidade.")

        # 2. Substituição documental da RESIDENCIA exige nova conferência apenas para a revisão substituída.
        upload("validacao/MOTORISTA/" + motorista_a, "RESIDENCIA", image=pdf_teste())
        Select(campo("parecer")).select_by_value("CONFERE")
        campo("conferencia").find_element(By.TAG_NAME, "button").click()
        navegador.switch_to.alert.accept()
        espera.until(lambda _: campo("aviso").text == "Conferência registrada.")
        for tipo in ("CNH", "FOTO_PERFIL", "ANTECEDENTES"):
            self.assertTrue(checkbox_doc(tipo).is_selected(), tipo)
        residencia = checkbox_doc("RESIDENCIA")
        self.assertFalse(residencia.is_enabled())
        self.assertFalse(residencia.is_selected())
        campo("identidade").click()
        campo("motivo").send_keys("Conferência após substituição")
        campo("decisao").find_element(By.CSS_SELECTOR, "button[value='APROVADO']").click()
        self.assertEqual(campo("aviso").text, "Visualize e marque todos os documentos exigidos antes de aprovar.")

        # 3. Trocar de cadastro limpa as marcações (inclusive ao retornar ao Motorista A).
        self._abrir_cadastro(navegador, espera, nome_b)
        for tipo in ("CNH", "FOTO_PERFIL", "ANTECEDENTES", "RESIDENCIA"):
            self.assertFalse(checkbox_doc(tipo).is_enabled())
            self.assertFalse(checkbox_doc(tipo).is_selected())
        self._abrir_cadastro(navegador, espera, nome_a)
        for tipo in ("CNH", "FOTO_PERFIL", "ANTECEDENTES", "RESIDENCIA"):
            self.assertFalse(checkbox_doc(tipo).is_enabled())
            self.assertFalse(checkbox_doc(tipo).is_selected())

        # 4. Revogar a sessão no banco durante análise documental limpa e redireciona para o login.
        sql(f"DELETE FROM sessoes_admin WHERE admin_id='{admin_id}'")
        campo("atualizarFila").click()
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        self._verificar_sem_erros_csp(navegador)

    def test_logout_falhas_e_isolamento_entre_abas(self):
        self.assertTrue(os.environ["PGDATABASE"].endswith("_test"))
        email_a = f"aba-a-{uuid.uuid4().hex[:8]}@fairgo.local"
        senha_a = "SenhaAbaA!123"
        id_a = criar_conta_admin("aba-a-" + uuid.uuid4().hex[:6], "Admin Aba A", email_a, senha_a)
        self.addCleanup(remover_conta_admin, id_a)

        email_b = f"aba-b-{uuid.uuid4().hex[:8]}@fairgo.local"
        senha_b = "SenhaAbaB!123"
        id_b = criar_conta_admin("aba-b-" + uuid.uuid4().hex[:6], "Admin Aba B", email_b, senha_b)
        self.addCleanup(remover_conta_admin, id_b)

        navegador = self._criar_navegador()
        espera = WebDriverWait(navegador, 15)
        campo = lambda id_el: navegador.find_element(By.ID, id_el)

        self._login_navegador(navegador, espera, email_a, senha_a, "Admin Aba A")

        # 1. Logout com falha de comunicação mantém usuário no painel e libera nova tentativa.
        navegador.set_network_conditions(offline=True, latency=0, throughput=0)
        try:
            campo("sair").click()
            espera.until(lambda _: "Falha de comunicação" in campo("aviso").text and campo("sair").is_enabled())
            self.assertIn("/admin/index.html", navegador.current_url)
        finally:
            navegador.set_network_conditions(offline=False, latency=0, throughput=0)

        # 2. Logout com falha CSRF (XSRF-TOKEN ausente) não encerra nem redireciona.
        navegador.delete_cookie("XSRF-TOKEN")
        campo("sair").click()
        espera.until(lambda _: "CSRF" in campo("aviso").text and campo("sair").is_enabled())
        self.assertIn("/admin/index.html", navegador.current_url)

        # Refresh restaura XSRF-TOKEN válido e mantém sessão ativa.
        navegador.refresh()
        espera.until(lambda _: "Admin Aba A" in campo("adminIdentificacao").text
                     and campo("aviso").text == "Fila atualizada.")

        # 3. Troca de administrador entre duas abas encerra contexto da aba anterior.
        aba_a = navegador.current_window_handle
        navegador.switch_to.new_window("tab")
        aba_b = navegador.current_window_handle
        navegador.get(URL + "/admin/index.html")
        espera.until(lambda _: "Admin Aba A" in campo("adminIdentificacao").text
                     and campo("aviso").text == "Fila atualizada.")
        campo("sair").click()
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        campo("email").send_keys(email_b)
        campo("senha").send_keys(senha_b)
        campo("entrar").click()
        espera.until(lambda _: "/admin/index.html" in navegador.current_url
                     and "Admin Aba B" in campo("adminIdentificacao").text)

        navegador.switch_to.window(aba_a)
        if "/admin/login.html" not in navegador.current_url:
            navegador.execute_script("window.dispatchEvent(new Event('focus'));")
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        navegador.switch_to.window(aba_b)
        navegador.refresh()
        espera.until(lambda _: "/admin/index.html" in navegador.current_url
                     and "Admin Aba B" in campo("adminIdentificacao").text)
        self._verificar_sem_erros_csp(navegador)

    def test_visualizador_pdf_multipagina_zoom_e_troca(self):
        self.assertTrue(os.environ["PGDATABASE"].endswith("_test"))
        email = f"pdf-{uuid.uuid4().hex[:8]}@fairgo.local"
        senha = "SenhaPdf!123"
        admin_id = criar_conta_admin("pdf-" + uuid.uuid4().hex[:6], "Admin PDF", email, senha)
        self.addCleanup(remover_conta_admin, admin_id)
        definir_sessao_admin(SessaoAdminHttp(email, senha))
        self.addCleanup(definir_sessao_admin, None)

        nome = "Motorista PDF " + uuid.uuid4().hex
        motorista = call("usuarios", 201, {"nome": nome, "email": uuid.uuid4().hex + "@example.com",
                                           "perfil": "MOTORISTA"}, "POST")["id"]
        upload("validacao/MOTORISTA/" + motorista, "CNH",
               {"ear": "true", "validade": "2099-12-31"}, image=pdf_teste(1))
        upload("validacao/MOTORISTA/" + motorista, "RESIDENCIA", image=pdf_teste(3))
        upload("validacao/MOTORISTA/" + motorista, "FOTO_PERFIL")
        upload("validacao/MOTORISTA/" + motorista, "ANTECEDENTES")

        placa = "PDF" + str(uuid.uuid4().int % 10000).zfill(4)
        veiculo = call("veiculos", 201, {"placa": placa, "motoristaId": motorista}, "POST")["id"]
        upload("validacao/VEICULO/" + veiculo, "CRLV", image=pdf_teste(2))

        navegador = self._criar_navegador()
        espera = WebDriverWait(navegador, 15)
        campo = lambda id_el: navegador.find_element(By.ID, id_el)

        self._login_navegador(navegador, espera, email, senha, "Admin PDF")
        self._abrir_cadastro(navegador, espera, nome)

        # 1. PDF de 3 páginas abre diretamente no painel sem exigir download e habilita conferência.
        linha_res = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='RESIDENCIA']]")
        cb_res = linha_res.find_element(By.TAG_NAME, "input")
        self.assertFalse(cb_res.is_enabled())
        linha_res.find_element(By.TAG_NAME, "button").click()
        espera.until(lambda _: campo("visor").is_displayed()
                     and campo("imagem").is_displayed()
                     and campo("indicadorPagina").text == "Página 1 de 3"
                     and cb_res.is_enabled())
        self.assertTrue(campo("pdf").is_displayed())
        self.assertFalse(campo("paginaAnterior").is_enabled())
        self.assertTrue(campo("proximaPagina").is_enabled())

        # 2. Zoom e ajuste à largura.
        self.assertEqual(campo("indicadorZoom").text, "Ajustado")
        campo("zoomMais").click()
        self.assertEqual(campo("indicadorZoom").text, "125%")
        self.assertIn("zoom-125", campo("imagem").get_attribute("class"))
        campo("zoomMenos").click()
        self.assertEqual(campo("indicadorZoom").text, "100%")
        campo("zoomAjustar").click()
        self.assertEqual(campo("indicadorZoom").text, "Ajustado")
        self.assertIn("ajustado", campo("imagem").get_attribute("class"))

        # 3. Navegação entre páginas.
        campo("proximaPagina").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 2 de 3")
        self.assertTrue(campo("paginaAnterior").is_enabled())
        self.assertTrue(campo("proximaPagina").is_enabled())
        campo("proximaPagina").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 3 de 3")
        self.assertFalse(campo("proximaPagina").is_enabled())
        campo("paginaAnterior").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 2 de 3")

        # 4. Fechamento e reabertura sucessivos (PDF 1 página e JPEG).
        campo("fechar").click()
        espera.until(lambda _: not campo("visor").is_displayed())
        linha_cnh = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='CNH']]")
        linha_cnh.find_element(By.TAG_NAME, "button").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 1 de 1")
        self.assertFalse(campo("paginaAnterior").is_enabled())
        self.assertFalse(campo("proximaPagina").is_enabled())
        campo("fechar").click()
        espera.until(lambda _: not campo("visor").is_displayed())

        linha_foto = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='FOTO_PERFIL']]")
        linha_foto.find_element(By.TAG_NAME, "button").click()
        espera.until(lambda _: campo("visor").is_displayed()
                     and campo("imagem").is_displayed()
                     and linha_foto.find_element(By.TAG_NAME, "input").is_enabled())
        self.assertFalse(campo("controlesPagina").is_displayed())
        self.assertFalse(campo("pdf").is_displayed())

        # 5. Troca para veículo fecha visor anterior e abre CRLV de 2 páginas.
        self._abrir_cadastro(navegador, espera, placa)
        self.assertFalse(campo("visor").is_displayed())
        linha_crlv = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='CRLV']]")
        linha_crlv.find_element(By.TAG_NAME, "button").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 1 de 2")

        # 6. Logout durante análise limpa visor e redireciona ao login.
        campo("sair").click()
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        self._verificar_sem_erros_csp(navegador)

    def test_visor_falhas_cancelamento_e_renderizacao_pendente(self):
        self.assertTrue(os.environ["PGDATABASE"].endswith("_test"))
        email = f"pdf-rev-{uuid.uuid4().hex[:8]}@fairgo.local"
        senha = "SenhaPdfRev!123"
        admin_id = criar_conta_admin("pdf-rev-" + uuid.uuid4().hex[:6], "Admin PDF Rev", email, senha)
        self.addCleanup(remover_conta_admin, admin_id)
        email_b = f"pdf-rev-b-{uuid.uuid4().hex[:8]}@fairgo.local"
        senha_b = "SenhaPdfRevB!123"
        admin_b_id = criar_conta_admin("pdf-rev-b-" + uuid.uuid4().hex[:6], "Admin PDF B", email_b, senha_b)
        self.addCleanup(remover_conta_admin, admin_b_id)
        definir_sessao_admin(SessaoAdminHttp(email, senha))
        self.addCleanup(definir_sessao_admin, None)

        nome = "Motorista Rev " + uuid.uuid4().hex
        motorista = call("usuarios", 201, {"nome": nome, "email": uuid.uuid4().hex + "@example.com",
                                           "perfil": "MOTORISTA"}, "POST")["id"]
        upload("validacao/MOTORISTA/" + motorista, "CNH",
               {"ear": "true", "validade": "2099-12-31"}, image=pdf_teste(1))
        upload("validacao/MOTORISTA/" + motorista, "RESIDENCIA", image=pdf_teste(3))
        upload("validacao/MOTORISTA/" + motorista, "FOTO_PERFIL")
        upload("validacao/MOTORISTA/" + motorista, "ANTECEDENTES")

        placa = "REV" + str(uuid.uuid4().int % 10000).zfill(4)
        veiculo = call("veiculos", 201, {"placa": placa, "motoristaId": motorista}, "POST")["id"]
        upload("validacao/VEICULO/" + veiculo, "CRLV", image=pdf_teste(2))

        navegador = self._criar_navegador()
        espera = WebDriverWait(navegador, 15)
        campo = lambda id_el: navegador.find_element(By.ID, id_el)

        def instalar_espiao_e_interceptador():
            navegador.execute_script("""
                if (!window.__blobsEspiao) {
                    const origCreate = URL.createObjectURL.bind(URL);
                    const origRevoke = URL.revokeObjectURL.bind(URL);
                    window.__blobsEspiao = { criadas: [], revogadas: [] };
                    URL.createObjectURL = (obj) => {
                        const url = origCreate(obj);
                        window.__blobsEspiao.criadas.push(url);
                        return url;
                    };
                    URL.revokeObjectURL = (url) => {
                        window.__blobsEspiao.revogadas.push(url);
                        return origRevoke(url);
                    };
                }
                if (!window.__origFetch) {
                    window.__origFetch = window.fetch.bind(window);
                }
                window.__simularErro = [];
                window.__pausarAlvo = null;
                window.__ignorarAbort = false;
                window.__pendentes = [];
                window.fetch = (url, opts) => {
                    if (typeof url === 'string' && url.endsWith('/paginas/2') && window.__simularErro.length) {
                        const status = window.__simularErro.shift();
                        return Promise.resolve(new Response('', {status}));
                    }
                    if (typeof url === 'string' && window.__pausarAlvo && url.includes(window.__pausarAlvo)) {
                        window.__pausarAlvo = null;
                        const ignorarAbort = window.__ignorarAbort;
                        window.__ignorarAbort = false;
                        const registro = { url, abortado: false, concluido: false, resolverTardiamente: null };
                        window.__pendentes.push(registro);
                        return new Promise((resolve, reject) => {
                            if (opts?.signal) {
                                opts.signal.addEventListener('abort', () => {
                                    registro.abortado = true;
                                    if (!ignorarAbort) {
                                        registro.concluido = true;
                                        reject(new DOMException('Aborted', 'AbortError'));
                                    }
                                });
                            }
                            registro.resolverTardiamente = () => {
                                window.__origFetch(url, { credentials: opts?.credentials, headers: opts?.headers })
                                    .then((resp) => {
                                        registro.concluido = true;
                                        resolve(resp);
                                    }, (err) => {
                                        registro.concluido = true;
                                        reject(err);
                                    });
                            };
                        });
                    }
                    return window.__origFetch(url, opts);
                };
            """)

        def aguardar_pendente(trecho_url):
            espera.until(lambda _: navegador.execute_script(
                "return (window.__pendentes || []).some(p => p.url.includes(arguments[0]) && !p.concluido);",
                trecho_url,
            ))

        def assert_blobs_revogados():
            stats = navegador.execute_script("return window.__blobsEspiao;")
            self.assertEqual(len(stats["criadas"]), len(stats["revogadas"]))

        def assert_sem_imagem_residual():
            src = campo("imagem").get_attribute("src")
            self.assertTrue(not src)
            self.assertFalse(campo("imagem").is_displayed())

        self._login_navegador(navegador, espera, email, senha, "Admin PDF Rev")
        self._abrir_cadastro(navegador, espera, nome)
        instalar_espiao_e_interceptador()

        # 1. Falhas 503 (saturação) e 504 (timeout) na página 2 restauram controles e permitem nova tentativa.
        linha_res = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='RESIDENCIA']]")
        linha_res.find_element(By.TAG_NAME, "button").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 1 de 3")

        navegador.execute_script("window.__simularErro = [503, 504];")
        campo("proximaPagina").click()
        espera.until(lambda _: "ocupado" in campo("visorEstado").text and campo("proximaPagina").is_enabled())
        self.assertEqual(campo("indicadorPagina").text, "Página 1 de 3")

        campo("proximaPagina").click()
        espera.until(lambda _: "Tempo excedido" in campo("visorEstado").text and campo("proximaPagina").is_enabled())
        self.assertEqual(campo("indicadorPagina").text, "Página 1 de 3")

        campo("proximaPagina").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 2 de 3")
        campo("fechar").click()
        espera.until(lambda _: not campo("visor").is_displayed())
        assert_sem_imagem_residual()
        assert_blobs_revogados()

        # 2a. Fechar o visualizador durante /paginas/1 efetivamente pendente (transporte ignorando abort).
        linha_cnh = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='CNH']]")
        cb_cnh = linha_cnh.find_element(By.TAG_NAME, "input")
        rev_cnh = cb_cnh.get_attribute("value")
        navegador.execute_script("window.__pausarAlvo = arguments[0] + '/paginas/1'; window.__ignorarAbort = true;", rev_cnh)
        linha_cnh.find_element(By.TAG_NAME, "button").click()
        aguardar_pendente(rev_cnh + "/paginas/1")
        self.assertFalse(cb_cnh.is_enabled())

        campo("fechar").click()
        espera.until(lambda _: not campo("visor").is_displayed())
        self.assertTrue(navegador.execute_script("return window.__pendentes.at(-1).abortado;"))
        navegador.execute_script("window.__pendentes.at(-1).resolverTardiamente();")
        espera.until(lambda _: navegador.execute_script("return window.__pendentes.at(-1).concluido;"))
        self.assertFalse(campo("visor").is_displayed())
        self.assertFalse(cb_cnh.is_enabled())
        assert_sem_imagem_residual()
        assert_blobs_revogados()

        # 2b. Trocar de documento durante /paginas/1 efetivamente pendente (resposta tardia descartada).
        linha_res = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='RESIDENCIA']]")
        cb_res = linha_res.find_element(By.TAG_NAME, "input")
        rev_res = cb_res.get_attribute("value")
        navegador.execute_script("window.__pausarAlvo = arguments[0] + '/paginas/1'; window.__ignorarAbort = true;", rev_cnh)
        linha_cnh.find_element(By.TAG_NAME, "button").click()
        aguardar_pendente(rev_cnh + "/paginas/1")

        linha_res.find_element(By.TAG_NAME, "button").click()
        espera.until(lambda _: campo("indicadorPagina").text == "Página 1 de 3" and cb_res.is_enabled())
        self.assertTrue(navegador.execute_script("return window.__pendentes.at(-1).abortado;"))
        self.assertFalse(cb_cnh.is_enabled())

        navegador.execute_script("window.__pendentes.at(-1).resolverTardiamente();")
        espera.until(lambda _: navegador.execute_script("return window.__pendentes.at(-1).concluido;"))
        self.assertEqual(campo("indicadorPagina").text, "Página 1 de 3")
        self.assertIn("RESIDENCIA", campo("visorTitulo").text)
        self.assertEqual(cb_res.get_attribute("value"), rev_res)
        self.assertTrue(cb_res.is_enabled())
        self.assertFalse(cb_cnh.is_enabled())
        campo("fechar").click()
        espera.until(lambda _: not campo("visor").is_displayed())
        assert_blobs_revogados()

        # 2c. Trocar de motorista para veículo durante /paginas/1 efetivamente pendente.
        navegador.execute_script("window.__pausarAlvo = arguments[0] + '/paginas/1'; window.__ignorarAbort = true;", rev_cnh)
        linha_cnh.find_element(By.TAG_NAME, "button").click()
        aguardar_pendente(rev_cnh + "/paginas/1")

        self._abrir_cadastro(navegador, espera, placa)
        self.assertFalse(campo("visor").is_displayed())
        self.assertTrue(navegador.execute_script("return window.__pendentes.at(-1).abortado;"))
        navegador.execute_script("window.__pendentes.at(-1).resolverTardiamente();")
        espera.until(lambda _: navegador.execute_script("return window.__pendentes.at(-1).concluido;"))
        self.assertFalse(campo("visor").is_displayed())
        assert_sem_imagem_residual()
        assert_blobs_revogados()

        # 2d. Alterar o contexto administrativo em outra aba durante /paginas/1 efetivamente pendente.
        linha_crlv = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='CRLV']]")
        cb_crlv = linha_crlv.find_element(By.TAG_NAME, "input")
        rev_crlv = cb_crlv.get_attribute("value")
        navegador.execute_script("window.__pausarAlvo = arguments[0] + '/paginas/1'; window.__ignorarAbort = false;", rev_crlv)
        linha_crlv.find_element(By.TAG_NAME, "button").click()
        aguardar_pendente(rev_crlv + "/paginas/1")
        self.assertFalse(cb_crlv.is_enabled())

        aba_a = navegador.current_window_handle
        navegador.switch_to.new_window("tab")
        navegador.get(URL + "/admin/index.html")
        espera.until(lambda _: "Admin PDF Rev" in campo("adminIdentificacao").text
                     and campo("aviso").text == "Fila atualizada.")
        campo("sair").click()
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        campo("email").send_keys(email_b)
        campo("senha").send_keys(senha_b)
        campo("entrar").click()
        espera.until(lambda _: "/admin/index.html" in navegador.current_url
                     and "Admin PDF B" in campo("adminIdentificacao").text)
        navegador.close()
        navegador.switch_to.window(aba_a)
        if "/admin/login.html" not in navegador.current_url:
            navegador.execute_script("window.dispatchEvent(new Event('focus'));")
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)

        # 2e. Encerrar a sessão administrativa (#sair) durante /paginas/1 efetivamente pendente.
        navegador.get(URL + "/admin/index.html")
        espera.until(lambda _: "Admin PDF B" in campo("adminIdentificacao").text
                     and campo("aviso").text == "Fila atualizada.")
        self._abrir_cadastro(navegador, espera, placa)
        instalar_espiao_e_interceptador()
        linha_crlv = campo("documentos").find_element(By.XPATH, ".//li[.//input[@data-tipo='CRLV']]")
        cb_crlv = linha_crlv.find_element(By.TAG_NAME, "input")
        rev_crlv = cb_crlv.get_attribute("value")
        navegador.execute_script("window.__pausarAlvo = arguments[0] + '/paginas/1'; window.__ignorarAbort = false;", rev_crlv)
        linha_crlv.find_element(By.TAG_NAME, "button").click()
        aguardar_pendente(rev_crlv + "/paginas/1")
        self.assertFalse(cb_crlv.is_enabled())

        campo("sair").click()
        espera.until(lambda _: "/admin/login.html" in navegador.current_url)
        self._verificar_sem_erros_csp(navegador)


if __name__ == "__main__":
    unittest.main(verbosity=2)
