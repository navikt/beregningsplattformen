SET lock_timeout = '5s';

ALTER TABLE trekkvedtak ADD COLUMN IF NOT EXISTS tidspkt_reberegn_kvalifisert TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP;