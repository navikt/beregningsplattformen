CREATE INDEX bestilling_usendt_idx
    ON skattekort.bestilling (neste_forsoek, id)
    WHERE sendt_tidspunkt IS NULL;
