-- Country where the company operates (ISO 3166-1 alpha-2). Every company so far is Dominican; from here on it is required.
ALTER TABLE companies ADD COLUMN country varchar(2) NOT NULL DEFAULT 'DO';
ALTER TABLE companies ALTER COLUMN country DROP DEFAULT;
