CREATE TABLE IF NOT EXISTS contas_driver (
    usuario_id uuid PRIMARY KEY REFERENCES usuarios(id),
    cpf char(11) NOT NULL UNIQUE,
    celular text NOT NULL,
    senha_hash text NOT NULL,
    nome_verificado boolean NOT NULL DEFAULT false,
    email_verificado boolean NOT NULL DEFAULT false,
    celular_verificado boolean NOT NULL DEFAULT false
);
CREATE TABLE IF NOT EXISTS sessoes_driver (
    digest char(64) PRIMARY KEY,
    usuario_id uuid NOT NULL REFERENCES contas_driver(usuario_id),
    expira_em timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS sessoes_driver_usuario ON sessoes_driver(usuario_id);
CREATE TABLE IF NOT EXISTS recuperacoes_driver (
    digest char(64) PRIMARY KEY,
    usuario_id uuid NOT NULL UNIQUE REFERENCES contas_driver(usuario_id),
    expira_em timestamptz NOT NULL
);
CREATE TABLE IF NOT EXISTS limites_driver (
    chave char(64) PRIMARY KEY,
    contador integer NOT NULL,
    ate timestamptz NOT NULL
);
CREATE INDEX IF NOT EXISTS limites_driver_ate ON limites_driver(ate);

CREATE TABLE IF NOT EXISTS desafios_contato_driver (
    usuario_id uuid NOT NULL REFERENCES contas_driver(usuario_id),
    canal text NOT NULL CHECK (canal IN ('EMAIL','CELULAR')),
    desafio uuid NOT NULL,
    prova bytea NOT NULL CHECK (octet_length(prova)=32),
    expira_em timestamptz NOT NULL,
    reenviar_em timestamptz NOT NULL,
    fim_janela timestamptz NOT NULL,
    emissoes integer NOT NULL CHECK (emissoes BETWEEN 1 AND 5),
    restantes integer NOT NULL CHECK (restantes BETWEEN 0 AND 5),
    PRIMARY KEY (usuario_id, canal)
);

ALTER TABLE recuperacoes_driver ADD COLUMN IF NOT EXISTS vinculo char(64);

CREATE OR REPLACE FUNCTION invalidar_recuperacao_email() RETURNS trigger LANGUAGE plpgsql AS '
BEGIN
    DELETE FROM recuperacoes_driver WHERE usuario_id=NEW.usuario_id;
    RETURN NEW;
END';
CREATE OR REPLACE FUNCTION desverificar_email_alterado() RETURNS trigger LANGUAGE plpgsql AS '
BEGIN
    UPDATE contas_driver SET email_verificado=false WHERE usuario_id=NEW.id;
    RETURN NEW;
END';
DO 'BEGIN
    IF NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid=''contas_driver''::regclass AND tgname=''recuperacao_email_revogado'') THEN
        CREATE TRIGGER recuperacao_email_revogado AFTER UPDATE OF email_verificado ON contas_driver
        FOR EACH ROW WHEN (NOT NEW.email_verificado) EXECUTE FUNCTION invalidar_recuperacao_email();
    END IF;
    IF NOT EXISTS (SELECT FROM pg_trigger WHERE tgrelid=''usuarios''::regclass AND tgname=''recuperacao_email_alterado'') THEN
        CREATE TRIGGER recuperacao_email_alterado AFTER UPDATE OF email ON usuarios
        FOR EACH ROW WHEN (OLD.email IS DISTINCT FROM NEW.email) EXECUTE FUNCTION desverificar_email_alterado();
    END IF;
END';

-- SEC-002.0 / SEC-002.0.1: a linha pai mantém a identidade e a ordem original da sessão.
DO 'BEGIN
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema() AND table_name=''sessoes_driver'' AND column_name=''emitida_em'') THEN
        ALTER TABLE sessoes_driver ADD COLUMN emitida_em timestamptz;
        UPDATE sessoes_driver SET emitida_em = COALESCE(expira_em - interval ''8 hours'', clock_timestamp());
        ALTER TABLE sessoes_driver ALTER COLUMN emitida_em SET NOT NULL;
        ALTER TABLE sessoes_driver ALTER COLUMN emitida_em SET DEFAULT clock_timestamp();
    END IF;
    IF NOT EXISTS (SELECT 1 FROM information_schema.columns WHERE table_schema=current_schema() AND table_name=''sessoes_driver'' AND column_name=''ultima_atividade_em'') THEN
        ALTER TABLE sessoes_driver ADD COLUMN ultima_atividade_em timestamptz;
        UPDATE sessoes_driver SET ultima_atividade_em = COALESCE(emitida_em, clock_timestamp());
        ALTER TABLE sessoes_driver ALTER COLUMN ultima_atividade_em SET NOT NULL;
        ALTER TABLE sessoes_driver ALTER COLUMN ultima_atividade_em SET DEFAULT clock_timestamp();
    END IF;
END';
CREATE TABLE IF NOT EXISTS renovacoes_driver (
    digest char(64) PRIMARY KEY,
    sessao char(64) NOT NULL REFERENCES sessoes_driver(digest) ON DELETE CASCADE,
    acesso char(64) NOT NULL UNIQUE,
    acesso_ate timestamptz NOT NULL,
    renovacao_ate timestamptz NOT NULL,
    atual boolean NOT NULL
);
CREATE INDEX IF NOT EXISTS renovacoes_driver_sessao ON renovacoes_driver(sessao);
CREATE UNIQUE INDEX IF NOT EXISTS renovacoes_driver_atual ON renovacoes_driver(sessao) WHERE atual;
CREATE INDEX IF NOT EXISTS sessoes_driver_expira ON sessoes_driver(expira_em);
CREATE INDEX IF NOT EXISTS renovacoes_driver_expira ON renovacoes_driver(renovacao_ate) WHERE atual;
