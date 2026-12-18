SET lock_timeout = '5s';

ALTER TABLE skattekort
    ADD COLUMN resultat_for_skattekort TEXT;
