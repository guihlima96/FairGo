CREATE TABLE IF NOT EXISTS contas_admin (
    id uuid PRIMARY KEY,
    identificador text NOT NULL UNIQUE,
    nome text NOT NULL,
    email text NOT NULL UNIQUE,
    senha_hash text NOT NULL,
    ativo boolean NOT NULL DEFAULT true,
    criado_em timestamptz NOT NULL DEFAULT clock_timestamp(),
    atualizado_em timestamptz NOT NULL DEFAULT clock_timestamp()
);

CREATE TABLE IF NOT EXISTS sessoes_admin (
    digest char(64) PRIMARY KEY,
    admin_id uuid NOT NULL REFERENCES contas_admin ON DELETE CASCADE,
    contexto uuid NOT NULL,
    expira_em timestamptz NOT NULL,
    criada_em timestamptz NOT NULL DEFAULT clock_timestamp()
);

ALTER TABLE sessoes_admin ADD COLUMN IF NOT EXISTS contexto uuid NOT NULL DEFAULT gen_random_uuid();

CREATE INDEX IF NOT EXISTS sessoes_admin_admin_idx ON sessoes_admin (admin_id);
CREATE INDEX IF NOT EXISTS sessoes_admin_expira_idx ON sessoes_admin (expira_em);
