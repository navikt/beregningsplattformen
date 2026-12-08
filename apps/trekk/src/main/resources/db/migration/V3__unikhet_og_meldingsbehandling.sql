ALTER TABLE trekkvedtak
    ALTER COLUMN ekstern_trekk_id SET NOT NULL,
    ADD CONSTRAINT unik_ekstern_trekk_id UNIQUE (ekstern_trekk_id),
    ADD COLUMN IF NOT EXISTS trekkalternativ TEXT NOT NULL
        CHECK (length(trekkalternativ) = 4 AND btrim(left(trekkalternativ, 3)) <> '' AND right(trekkalternativ, 1) IN ('D', 'M', 'P'));

ALTER TABLE trekkperiode
    ADD CONSTRAINT unik_trekkperiode UNIQUE NULLS NOT DISTINCT (trekkvedtak_id, dato_fom),
    ADD CONSTRAINT gyldig_trekkperiode CHECK (dato_tom IS NULL OR dato_tom >= dato_fom),
    ADD CONSTRAINT gyldig_satstype CHECK (satstype IN ('D', 'M', 'P'));

ALTER TABLE trekk_i_fagomraade
    ADD CONSTRAINT unikt_trekkfagomraade UNIQUE (trekkvedtak_id, fagomraade_kode);

ALTER TABLE trekkvedtak_historikk
    ADD COLUMN IF NOT EXISTS jms_melding_id TEXT UNIQUE;

ALTER TABLE trekkvedtak_historikk
    ADD COLUMN IF NOT EXISTS trekkvedtak_id BIGINT REFERENCES trekkvedtak (id) DEFERRABLE;