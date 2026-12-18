SET lock_timeout = '5s';

ALTER TABLE trekkvedtak_historikk
    ADD COLUMN IF NOT EXISTS lagring_ok BOOLEAN,
    ADD COLUMN IF NOT EXISTS feilmelding TEXT;
