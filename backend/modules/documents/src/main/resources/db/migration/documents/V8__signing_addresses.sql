-- Every address that was sent to a signer keeps working, so an open page or an older email does not end with the next email.
ALTER TABLE documents.signer ADD COLUMN tokens bytea[] NOT NULL DEFAULT '{}';
UPDATE documents.signer SET tokens = ARRAY[token_hash] WHERE token_hash IS NOT NULL;
ALTER TABLE documents.signer DROP COLUMN token_hash;
