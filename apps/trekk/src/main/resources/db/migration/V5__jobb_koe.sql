
CREATE TABLE jobb (
    id              BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    type            TEXT        NOT NULL,
    status          TEXT        NOT NULL DEFAULT 'KLAR',
    neste_kjoring   TIMESTAMPTZ NOT NULL DEFAULT now(),
    parameters      TEXT,
    payload         TEXT,
    prioritet       INT         NOT NULL DEFAULT 30,
    antall_forsok   INT         NOT NULL DEFAULT 0,
    opprettet_tid   TIMESTAMPTZ NOT NULL DEFAULT now(),
    sist_endret     TIMESTAMPTZ NOT NULL DEFAULT now(),
    plukket_tid     TIMESTAMPTZ
);

CREATE TABLE jobb_historikk (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    jobb_id       BIGINT      NOT NULL REFERENCES jobb (id),
    status        TEXT        NOT NULL,
    feilmelding   TEXT,
    opprettet_tid TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE jobb_arkiv (
    id              BIGINT PRIMARY KEY,
    type            TEXT        NOT NULL,
    status          TEXT        NOT NULL,
    neste_kjoring   TIMESTAMPTZ NOT NULL,
    parameters      TEXT,
    payload         TEXT,
    prioritet       INT         NOT NULL,
    antall_forsok   INT         NOT NULL,
    opprettet_tid   TIMESTAMPTZ NOT NULL,
    sist_endret     TIMESTAMPTZ NOT NULL,
    arkivert_tid    TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE jobb_historikk_arkiv (
    id            BIGINT PRIMARY KEY,
    jobb_id       BIGINT      NOT NULL,
    status        TEXT        NOT NULL,
    feilmelding   TEXT,
    opprettet_tid TIMESTAMPTZ NOT NULL,
    arkivert_tid  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_jobb_plukk ON jobb (status, neste_kjoring, prioritet, id)
    WHERE status IN ('KLAR', 'FEILET');

CREATE INDEX idx_jobb_plukket ON jobb (plukket_tid)
    WHERE status = 'PLUKKET';

CREATE INDEX idx_historikk_jobb ON jobb_historikk (jobb_id);
CREATE INDEX idx_historikk_arkiv_jobb ON jobb_historikk_arkiv (jobb_id);
