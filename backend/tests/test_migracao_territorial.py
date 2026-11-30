"""Ensaio da REG-001.3 em bancos descartáveis do CI PostgreSQL."""
import concurrent.futures
import os
import re
import subprocess
import tempfile
from pathlib import Path
from uuid import uuid4

origem = os.environ["PGDATABASE"]
assert origem.endswith("_test")
rodada = uuid4().hex
novo = f"reg0013_novo_{rodada}_test"
copia = f"reg0013_copia_{rodada}_test"


def comando(*args):
    return subprocess.check_output(args, text=True).strip()


def sql(db, query):
    return comando("psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-d", db, "-c", query)


def aplicar(db, arquivo):
    comando("psql", "-Xq", "-v", "ON_ERROR_STOP=1", "-1", "-d", db, "-f", arquivo)


def assinatura(db):
    tabelas = ("usuarios", "contas_driver", "documentos_cadastro", "decisoes_cadastro", "limites_municipais")
    return [sql(db, f"SELECT count(*), md5(string_agg(md5(t::text), '' ORDER BY md5(t::text))) FROM {t} t")
            for t in tabelas]


def inserir(versao, inicio, fim, estado):
    return f"""INSERT INTO politicas_territoriais
        (requisito,escopo,municipio,classificacao,versao,valor_inteiro,inicio,fim,fonte,artigo,estado,autor,justificativa)
        VALUES ('IDADE_MAXIMA','MUNICIPAL','3549904','LEGAL',{versao},7,'{inicio}','{fim}',
                'fixture fictícia','teste','{estado}','CI','ensaio descartável')"""


def vigentes(data):
    return sql(copia, f"SELECT versao FROM politicas_aplicaveis('{data}') WHERE municipio='3549904'")


migracao = "migrations/reg-001-3.sql"
comando("createdb", novo)
comando("createdb", copia)
with tempfile.TemporaryDirectory() as d:
    backup = str(Path(d) / "base.dump")
    comando("pg_dump", "-Fc", "-f", backup, origem)
    comando("pg_restore", "--exit-on-error", "-d", copia, backup)
    antes = assinatura(origem)
    assert assinatura(copia) == antes
    for nome in ("schema", "validacao", "driver", "identidade"):
        aplicar(novo, f"src/main/resources/{nome}.sql")
    for db in (novo, copia):
        aplicar(db, migracao)
        aplicar(db, migracao)
        assert sql(db, "SELECT count(*) FROM municipios") == "1"
        assert sql(db, "SELECT count(*) FROM politicas_aplicaveis(current_date)") == "0"
        assert sql(db, """SELECT count(*) FROM (
            SELECT ibge,idade_maxima FROM parametros_municipais_legados WHERE origem='LEGADO'
            EXCEPT ALL SELECT ibge,idade_maxima FROM limites_municipais) dif""") == "0"
    assert assinatura(copia) == antes
    sql(copia, inserir(1, "2025-01-01", "2026-01-01", "PROPOSTA"))
    assert vigentes("2025-01-01") == ""
    sql(copia, inserir(2, "2025-01-01", "2026-01-01", "PUBLICADA"))
    sql(copia, inserir(3, "2026-01-01", "2027-01-01", "PUBLICADA"))
    assert [vigentes(d) for d in ("2024-12-31","2025-01-01","2025-12-31","2026-01-01","2027-01-01")] == ["","2","2","3",""]

    def publicar(versao):
        return subprocess.run(
            ["psql", "-XAt", "-v", "ON_ERROR_STOP=1", "-v", "VERBOSITY=verbose", "-d", copia,
             "-c", inserir(versao, "2027-01-01", "2028-01-01", "PUBLICADA")],
            capture_output=True, text=True, timeout=20,
            env={**os.environ, "LC_ALL": "C", "PGOPTIONS": "-c statement_timeout=10000",
                 "PGCONNECT_TIMEOUT": "5"})

    def sqlstate(resultado):
        erros = re.findall(r"^ERROR:\s+([A-Z0-9]{5}):", resultado.stderr, re.MULTILINE)
        assert resultado.returncode != 0 and len(erros) == 1, (
            f"Esperado um erro SQL identificável: rc={resultado.returncode}, stderr={resultado.stderr!r}")
        return erros[0]

    versoes = (4, 5)
    with concurrent.futures.ThreadPoolExecutor(2) as pool:
        resultados = dict(zip(versoes, pool.map(publicar, versoes)))
    vencedoras = [v for v, r in resultados.items() if r.returncode == 0]
    assert len(vencedoras) == 1, f"Esperado um commit entre as duas publicações: {resultados}"
    rejeitada = next(v for v in versoes if v not in vencedoras)
    erro = sqlstate(resultados[rejeitada])
    assert erro in {"23P01", "40P01"}, f"SQLSTATE inesperado para versão {rejeitada}: {erro}"
    if erro == "40P01":
        repeticao = publicar(rejeitada)
        assert sqlstate(repeticao) == "23P01", f"Repetição após deadlock: {repeticao.stderr!r}"

    gravadas = sql(copia, """SELECT versao FROM politicas_territoriais
        WHERE requisito='IDADE_MAXIMA' AND territorio='3549904' AND estado='PUBLICADA'
        AND daterange(inicio,fim,'[)') && daterange('2027-01-01','2028-01-01','[)')""")
    assert gravadas == str(vencedoras[0]), f"Publicações sobrepostas: esperado {vencedoras}, obtido {gravadas!r}"
    print(f"Concorrência {rodada}: SQLSTATE={erro}, versão persistida={gravadas}")
    aplicar(copia, "migrations/reg-001-3-rollback.sql")
    assert assinatura(copia) == antes
    assert sql(copia, "SELECT to_regclass('politicas_territoriais') IS NULL") == "t"
print("REG-001.3: migração, vigência, concorrência, restauração e rollback aprovados")
comando("dropdb", copia)
comando("dropdb", novo)
