-- Oppretter jobbkø, statushistorikk og arkiv for nye databaser.

CREATE TABLE JOBB (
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

CREATE TABLE JOBB_HISTORIKK (
    id            BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    jobb_id       BIGINT      NOT NULL REFERENCES JOBB (id),
    status        TEXT        NOT NULL,
    feilmelding   TEXT,
    opprettet_tid TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE JOBB_ARKIV (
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

CREATE TABLE JOBB_HISTORIKK_ARKIV (
    id            BIGINT PRIMARY KEY,
    jobb_id       BIGINT      NOT NULL,
    status        TEXT        NOT NULL,
    feilmelding   TEXT,
    opprettet_tid TIMESTAMPTZ NOT NULL DEFAULT now(),
    arkivert_tid  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX idx_jobb_plukk ON JOBB (status, neste_kjoring, prioritet, id)
    WHERE status IN ('KLAR', 'FEILET');

CREATE INDEX idx_jobb_plukket ON JOBB (plukket_tid)
    WHERE status = 'PLUKKET';

CREATE INDEX idx_historikk_jobb ON JOBB_HISTORIKK (jobb_id);
CREATE INDEX idx_historikk_arkiv_jobb ON JOBB_HISTORIKK_ARKIV (jobb_id);
