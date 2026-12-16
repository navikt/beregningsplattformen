SET LOCAL lock_timeout = '5s';

ALTER TABLE skattekort.bestilling
    ADD COLUMN sendt_tidspunkt TIMESTAMPTZ,
    ADD COLUMN neste_forsoek TIMESTAMPTZ NOT NULL DEFAULT now(),
    ADD COLUMN antall_forsoek INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN lease_token UUID,
    ADD COLUMN lease_utloeper TIMESTAMPTZ;
