-- Executar via psql -X -v ON_ERROR_STOP=1 -1 -f com a identidade de migração.
CREATE EXTENSION IF NOT EXISTS btree_gist;
CREATE TABLE IF NOT EXISTS municipios (
    ibge text PRIMARY KEY CHECK (ibge ~ '^[0-9]{7}$'),
    nome text NOT NULL CHECK (btrim(nome) <> ''),
    uf text NOT NULL CHECK (uf ~ '^[A-Z]{2}$'),
    fonte text NOT NULL CHECK (btrim(fonte) <> '')
);
INSERT INTO municipios VALUES ('3549904','São José dos Campos','SP',
    'https://www.ibge.gov.br/cidades-e-estados/sp/sao-jose-dos-campos.html')
ON CONFLICT (ibge) DO NOTHING;

-- Identificação das linhas legadas por referência direta, inclusive códigos sem catálogo.
CREATE OR REPLACE VIEW parametros_municipais_legados AS
    SELECT ibge, idade_maxima, 'LEGADO'::text AS origem FROM limites_municipais;

CREATE TABLE IF NOT EXISTS politicas_territoriais (
    requisito text NOT NULL CHECK (requisito IN ('IDADE_MAXIMA','PORTAS_MINIMAS','AR_CONDICIONADO')),
    escopo text NOT NULL CHECK (escopo IN ('GERAL','FEDERAL','MUNICIPAL')),
    municipio text REFERENCES municipios(ibge),
    territorio text GENERATED ALWAYS AS (coalesce(municipio, escopo)) STORED,
    classificacao text NOT NULL CHECK (classificacao IN ('LEGAL','COMERCIAL')),
    versao integer NOT NULL CHECK (versao > 0),
    valor_inteiro integer,
    valor_booleano boolean,
    inicio date NOT NULL,
    fim date CHECK (fim > inicio),
    fonte text NOT NULL CHECK (btrim(fonte) <> ''),
    artigo text,
    estado text NOT NULL CHECK (estado IN ('PROPOSTA','PUBLICADA')),
    autor text NOT NULL CHECK (btrim(autor) <> ''),
    justificativa text NOT NULL CHECK (btrim(justificativa) <> ''),
    registrado_em timestamptz NOT NULL DEFAULT current_timestamp,
    CHECK ((escopo = 'MUNICIPAL') = (municipio IS NOT NULL)),
    CHECK (classificacao <> 'LEGAL' OR nullif(btrim(artigo),'') IS NOT NULL),
    CHECK (CASE WHEN requisito = 'AR_CONDICIONADO' THEN valor_booleano IS NOT NULL AND valor_inteiro IS NULL
                ELSE valor_booleano IS NULL AND valor_inteiro IS NOT NULL AND valor_inteiro >= 0 END),
    PRIMARY KEY (requisito, territorio, versao),
    EXCLUDE USING gist (requisito WITH =, territorio WITH =, daterange(inicio,fim,'[)') WITH &&)
        WHERE (estado = 'PUBLICADA')
);
CREATE OR REPLACE FUNCTION politicas_aplicaveis(data_referencia date)
RETURNS SETOF politicas_territoriais LANGUAGE sql STABLE AS $$
    SELECT * FROM politicas_territoriais WHERE estado='PUBLICADA'
      AND daterange(inicio,fim,'[)') @> data_referencia
$$;
