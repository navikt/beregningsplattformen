SET lock_timeout = '5s';

ALTER TABLE trekkperiode DROP COLUMN IF EXISTS feil_reg;
ALTER TABLE trekk_i_fagomraade DROP COLUMN IF EXISTS aktiv;
