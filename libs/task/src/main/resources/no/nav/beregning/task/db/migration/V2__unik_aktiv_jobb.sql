ALTER TABLE JOBB ADD COLUMN unik_noekkel TEXT;

CREATE UNIQUE INDEX idx_jobb_unik_noekkel ON JOBB (unik_noekkel)
    WHERE unik_noekkel IS NOT NULL;
