SET lock_timeout = '5s';

ALTER TABLE skattekort
    ADD COLUMN sokos_skattekort_id BIGINT UNIQUE;
